package vn.htmltts.reader;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One Android shell opens any user's standalone HTML lessons. */
public final class MainActivity extends Activity implements TtsBackgroundService.Listener {
    private static final int PICK_HTML = 301;
    private WebView web;
    private TtsBackgroundService tts;
    private boolean bound = false;
    private boolean bindingRequested = false;
    private TextView status, filename, voiceButton, speedButton, audioInfo;
    private Button pauseButton, originalButton, directAudioButton;
    private String currentTitle = "Essays 15–22";
    private String selectedVoice = "";
    private volatile boolean preferOriginal = true;
    private final ArrayList<File> extractedAudio = new ArrayList<>();
    private float rate = .90f;
    private boolean servicePaused, servicePlaying;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            tts = ((TtsBackgroundService.LocalBinder) binder).get();
            bound = true;
            tts.listen(MainActivity.this);
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            tts = null; bound = false;
        }
    };

    private int dp(int value) {
        return (int) (getResources().getDisplayMetrics().density * value + .5f);
    }
    private Button button(String caption, View.OnClickListener click) {
        Button b = new Button(this);
        b.setAllCaps(false); b.setText(caption); b.setTextSize(12);
        b.setOnClickListener(click);
        b.setPadding(dp(8), 0, dp(8), 0);
        return b;
    }
    private TextView text(String s, int size) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(Color.rgb(28, 45, 68)); t.setPadding(dp(9), dp(5), dp(9), dp(5));
        return t;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        selectedVoice = getSharedPreferences("reader", MODE_PRIVATE).getString("voice", "");
        rate = getSharedPreferences("reader", MODE_PRIVATE).getFloat("rate", .90f);
        preferOriginal = getSharedPreferences("reader", MODE_PRIVATE).getBoolean("prefer_original", true);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 72);
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(245,248,253));
        root.setFitsSystemWindows(true);
        filename = text(currentTitle, 13); filename.setSingleLine(true);
        filename.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        root.addView(filename, new LinearLayout.LayoutParams(-1, dp(27)));
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL); controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(button("📂 Mở HTML", v -> openPicker()));
        controls.addView(button("▶ Đọc từ câu chọn", v -> callJs("window.__NativeReader&&window.__NativeReader.readFromSelection();")));
        directAudioButton = button("🎧 Phát tiếng gốc", v -> chooseAndPlayOriginal());
        controls.addView(directAudioButton);
        pauseButton = button("⏸ Tạm dừng", v -> sendAction(servicePaused ? TtsBackgroundService.RESUME : TtsBackgroundService.PAUSE));
        controls.addView(pauseButton);
        controls.addView(button("⏹ Dừng", v -> sendAction(TtsBackgroundService.STOP)));
        controls.addView(button("⏭ Câu sau", v -> sendAction(TtsBackgroundService.NEXT)));
        strip.addView(controls); root.addView(strip, new LinearLayout.LayoutParams(-1, dp(51)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        voiceButton = text("🎙 Giọng máy", 12);
        voiceButton.setOnClickListener(v -> chooseVoice());
        speedButton = text("⏱ " + String.format(Locale.ROOT, "%.2f", rate) + "×", 12);
        speedButton.setOnClickListener(v -> chooseSpeed());
        originalButton = button(preferOriginal ? "🎧 Gốc ưu tiên" : "🎙 Chỉ TTS", v -> {
            preferOriginal = !preferOriginal;
            getSharedPreferences("reader", MODE_PRIVATE).edit()
                .putBoolean("prefer_original", preferOriginal).apply();
            originalButton.setText(preferOriginal ? "🎧 Gốc ưu tiên" : "🎙 Chỉ TTS");
            Toast.makeText(this, preferOriginal ?
                "Có bản ghi âm gốc thì nghe gốc, không có sẽ dùng TTS Android" :
                "Đã chọn chỉ dùng TTS Android", Toast.LENGTH_LONG).show();
        });
        row.addView(originalButton, new LinearLayout.LayoutParams(0, dp(36), 2));
        row.addView(voiceButton, new LinearLayout.LayoutParams(0, dp(36), 2));
        row.addView(speedButton, new LinearLayout.LayoutParams(0, dp(36), 1));
        root.addView(row);
        audioInfo = text("🎧 Đang tìm âm thanh gốc…", 12);
        audioInfo.setSingleLine(true);
        audioInfo.setTextColor(Color.rgb(5, 113, 90));
        root.addView(audioInfo, new LinearLayout.LayoutParams(-1, dp(26)));
        status = text("Chọn câu hoặc phát bản thu gốc trực tiếp.", 11);
        status.setSingleLine(true);
        root.addView(status, new LinearLayout.LayoutParams(-1, dp(28)));
        web = new WebView(this);
        WebSettings cfg = web.getSettings();
        cfg.setJavaScriptEnabled(true);
        cfg.setDomStorageEnabled(true);
        cfg.setAllowFileAccess(false);
        cfg.setAllowContentAccess(false);
        cfg.setAllowFileAccessFromFileURLs(false);
        cfg.setAllowUniversalAccessFromFileURLs(false);
        cfg.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new BrowserBridge(), "AndroidReader");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !"offline-tts.local".equalsIgnoreCase(request.getUrl().getHost());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                // No internet and no file:// access in a page with a JavaScript bridge.
                if ("http".equals(url.getScheme()) || "https".equals(url.getScheme())) {
                    return new WebResourceResponse("text/plain", "UTF-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        showVoiceCaption();
        loadLastOrSample();
    }

    @Override protected void onStart() {
        super.onStart();
        bindingRequested = bindService(new Intent(this, TtsBackgroundService.class), connection, Context.BIND_AUTO_CREATE);
    }
    @Override protected void onStop() {
        if (bindingRequested) {
            if (tts != null) tts.listen(null);
            unbindService(connection); bindingRequested = false; bound = false; tts = null;
        }
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (web != null) { web.removeJavascriptInterface("AndroidReader"); web.destroy(); web = null; }
        super.onDestroy();
    }

    private void chooseVoice() {
        if (tts == null) { Toast.makeText(this, "Đang khởi tạo TTS Android, thử lại.", Toast.LENGTH_SHORT).show(); return; }
        JSONArray voices = tts.availableVoices();
        final String[] ids = new String[voices.length() + 1];
        final String[] labels = new String[ids.length];
        ids[0] = ""; labels[0] = "Giọng tiếng Anh mặc định của thiết bị";
        for (int i = 0; i < voices.length(); i++) {
            JSONObject row = voices.optJSONObject(i);
            ids[i + 1] = row == null ? "" : row.optString("id");
            labels[i + 1] = row == null ? "" :
                row.optString("lang") + " • " + row.optString("name") +
                (row.optBoolean("network") ? " (cần mạng)" : " (có trên máy)");
        }
        new AlertDialog.Builder(this).setTitle("Chọn một giọng TTS Android")
            .setSingleChoiceItems(labels, indexOf(ids, selectedVoice), (dialog, which) -> {
                selectedVoice = ids[which];
                getSharedPreferences("reader", MODE_PRIVATE).edit().putString("voice", selectedVoice).apply();
                tts.selectVoice(selectedVoice);
                showVoiceCaption(); dialog.dismiss();
            })
            .setNegativeButton("Đóng", null).show();
    }
    private static int indexOf(String[] items, String key) {
        for (int i = 0; i < items.length; i++) if (items[i].equals(key)) return i;
        return 0;
    }
    private void showVoiceCaption() {
        if (voiceButton != null) voiceButton.setText(selectedVoice.isEmpty()
            ? "🎙 Giọng mặc định · chạm để đổi"
            : "🎙 " + selectedVoice);
    }
    private void chooseSpeed() {
        final float[] options = {.7f, .8f, .9f, 1f, 1.1f, 1.25f, 1.4f};
        String[] titles = new String[options.length];
        for (int i=0; i<options.length; i++) titles[i] = String.format(Locale.ROOT, "%.2f×", options[i]);
        new AlertDialog.Builder(this).setTitle("Tốc độ đọc")
            .setItems(titles, (dialog, pos) -> {
                rate = options[pos];
                getSharedPreferences("reader", MODE_PRIVATE).edit().putFloat("rate", rate).apply();
                speedButton.setText("⏱ " + titles[pos]);
                if (tts != null) tts.updateRate(rate);
            }).show();
    }
    private void openPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/html", "application/xhtml+xml", "application/octet-stream", "text/plain"});
        startActivityForResult(i, PICK_HTML);
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_HTML || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = displayName(uri);
        if (!name.toLowerCase(Locale.ROOT).endsWith(".html") && !name.toLowerCase(Locale.ROOT).endsWith(".htm")) {
            Toast.makeText(this, "Hãy chọn file .html hoặc .htm", Toast.LENGTH_LONG).show(); return;
        }
        File target = new File(getFilesDir(), "last_opened.html");
        try (InputStream input = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(target)) {
            if (input == null) throw new IOException("Không thể đọc file");
            byte[] buf = new byte[32768]; int n; long length = 0;
            while ((n = input.read(buf)) != -1) {
                length += n;
                if (length > 35L * 1024 * 1024) throw new IOException("File lớn hơn 35 MB");
                out.write(buf, 0, n);
            }
            getSharedPreferences("reader", MODE_PRIVATE).edit()
                .putString("last_title", name).apply();
            currentTitle = name;
            sendAction(TtsBackgroundService.STOP);
            loadHtml(readBytes(new FileInputStream(target)));
        } catch (Exception ex) {
            target.delete();
            Toast.makeText(this, "Không thể mở HTML: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
    private String displayName(Uri uri) {
        String name = "Bài học.html";
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int column = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) name = c.getString(column);
            }
        } catch (Exception ignored) {}
        return name;
    }
    private static byte[] readBytes(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[16384]; int len;
            while ((len = input.read(b)) != -1) out.write(b, 0, len);
            return out.toByteArray();
        }
    }
    private String asset(String path) throws IOException { return new String(readBytes(getAssets().open(path)), StandardCharsets.UTF_8); }
    private void loadLastOrSample() {
        File last = new File(getFilesDir(), "last_opened.html");
        try {
            if (last.exists()) {
                currentTitle = getSharedPreferences("reader", MODE_PRIVATE)
                    .getString("last_title", "Bài học HTML");
                loadHtml(readBytes(new FileInputStream(last)));
            } else { loadHtml(asset("essays_15_22.html").getBytes(StandardCharsets.UTF_8)); }
        } catch (Exception e) { Toast.makeText(this, "Lỗi mở file: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    private String unpackOriginalSound(String raw) throws IOException {
        // Preserve user's original HTML file on disk. Extract only real recordings.
        synchronized (extractedAudio) {
            for (File f : extractedAudio) if (f.exists()) f.delete();
            extractedAudio.clear();
        }

        // Five Essays: the full chapter MP3s are quoted base64 strings in
        // const TRACKS=[...], while CLIPS holds 1000+ short word/sentence files.
        // Extract TRACKS in chapter order: DO NOT sort by size.
        boolean hasChapterTracks = false;
        Matcher tracks = Pattern.compile(
            "(?s)\\bconst\\s+TRACKS\\s*=\\s*\\[(.*?)\\]\\s*;").matcher(raw);
        if (tracks.find()) {
            String list = tracks.group(1);
            Matcher chunks = Pattern.compile("\"([A-Za-z0-9+/]{60000,}={0,2})\"").matcher(list);
            StringBuffer cleaned = new StringBuffer();
            int chapterIndex = 0;
            while (chunks.find()) {
                String replacement = chunks.group(0);
                if (chapterIndex < 12 && chunks.group(1).length() < 40_000_000) {
                    try {
                        byte[] content = Base64.decode(chunks.group(1), Base64.DEFAULT);
                        if (content.length >= 48000) {
                            File target = new File(getFilesDir(), "original_track_" + chapterIndex + ".mp3");
                            try (FileOutputStream out = new FileOutputStream(target)) {
                                out.write(content);
                            }
                            synchronized (extractedAudio) { extractedAudio.add(target); }
                            chapterIndex++;
                            replacement = "\"\"";
                        }
                    } catch (IllegalArgumentException e) {
                        // Bad track stays in the HTML and can still be handled normally.
                    }
                }
                chunks.appendReplacement(cleaned, Matcher.quoteReplacement(replacement));
            }
            chunks.appendTail(cleaned);
            if (chapterIndex > 0) {
                raw = raw.substring(0, tracks.start(1)) + cleaned +
                      raw.substring(tracks.end(1));
                hasChapterTracks = true;
            }
        }

        // Other lessons: first sizable embedded audio is the full recording
        // (R673 audio/mp4, PHP lesson full MP3). Do not mistakenly promote
        // per-word clips or no-sleep tones to full-lesson narration.
        if (!hasChapterTracks) {
            final Pattern mediaPattern = Pattern.compile(
                "data:(audio/[a-zA-Z0-9.+-]+|video/mp4);base64,([A-Za-z0-9+/=\\r\\n]{60000,})",
                Pattern.CASE_INSENSITIVE);
            Matcher media = mediaPattern.matcher(raw);
            StringBuffer cleaned = new StringBuffer();
            boolean extractedFull = false;
            while (media.find()) {
                String replacement = media.group(0);
                String mime = media.group(1).toLowerCase(Locale.ROOT);
                String encoded = media.group(2);
                if (!extractedFull && encoded.length() < 60_000_000) {
                    try {
                        byte[] content = Base64.decode(encoded, Base64.DEFAULT);
                        if (content.length > 120_000) {
                            String ext = mime.contains("mp4") || mime.contains("aac") ? ".m4a" :
                                mime.contains("wav") ? ".wav" :
                                mime.contains("ogg") ? ".ogg" : ".mp3";
                            File target = new File(getFilesDir(), "original_full" + ext);
                            try (FileOutputStream out = new FileOutputStream(target)) {
                                out.write(content);
                            }
                            synchronized (extractedAudio) { extractedAudio.add(target); }
                            extractedFull = true;
                            replacement = "data:" + mime + ";base64,";
                        }
                    } catch (IllegalArgumentException e) {
                        // No decoded recording: retain its original HTML representation.
                    }
                }
                media.appendReplacement(cleaned, Matcher.quoteReplacement(replacement));
            }
            media.appendTail(cleaned);
            raw = cleaned.toString();
        }
        return raw;
    }

    private void showSourceCount() {
        if (audioInfo == null) return;
        int count; long bytes=0;
        synchronized (extractedAudio) {
            count=extractedAudio.size();
            for(File f : extractedAudio) bytes+=f.length();
        }
        if(count>0) {
            audioInfo.setText("✅ Tìm thấy " + count + " bản ghi âm gốc · " +
                String.format(Locale.ROOT, "%.1f MB", bytes/1048576.0) +
                " · Bấm 🎧 Phát tiếng gốc để kiểm tra");
            directAudioButton.setEnabled(true);
        } else {
            audioInfo.setText("⚠️ File này chưa tìm được bản thu nhúng · dùng giọng TTS");
            directAudioButton.setEnabled(false);
        }
    }
    private void chooseAndPlayOriginal() {
        final ArrayList<File> sources;
        synchronized (extractedAudio) { sources = new ArrayList<>(extractedAudio); }
        if (sources.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Kiểm tra âm thanh gốc")
                .setMessage("Không có bản ghi âm nhúng nào được trích xuất từ file HTML hiện tại.")
                .setPositiveButton("Đóng", null).show();
            return;
        }
        if (sources.size() == 1) {
            playOriginalDirect(0);
            return;
        }
        String[] options = new String[sources.size()];
        for(int i=0; i<sources.size(); i++) {
            options[i] = "Bản thu " + (i+1) + " · " +
                String.format(Locale.ROOT,"%.1f MB",sources.get(i).length()/1048576.0);
        }
        new AlertDialog.Builder(this).setTitle("Chọn bản ghi âm gốc")
            .setItems(options,(dialog,which)->playOriginalDirect(which))
            .setNegativeButton("Hủy",null).show();
    }
    private void playOriginalDirect(int n) {
        final File source;
        synchronized (extractedAudio) {
            if(n<0 || n>=extractedAudio.size()) return;
            source=extractedAudio.get(n);
        }
        if(!source.isFile() || source.length()<48000) {
            Toast.makeText(this, "Bản ghi âm không còn tồn tại hoặc bị lỗi",Toast.LENGTH_LONG).show();
            return;
        }
        Intent i=new Intent(this,TtsBackgroundService.class)
            .setAction(TtsBackgroundService.ORIGINAL);
        i.putExtra("file",source.getAbsolutePath());
        i.putExtra("cues","[]");
        i.putExtra("index",0);
        i.putExtra("single",false);
        i.putExtra("repeatOne",false);
        i.putExtra("repeatAll",false);
        i.putExtra("title",currentTitle+" · bản gốc "+(n+1));
        i.putExtra("rate",1.0f);
        status.setText("Đang mở bản gốc " +(n+1)+ " · " + source.length() + " bytes");
        startSpeaking(i);
    }

    private void loadHtml(byte[] data) throws IOException {
        // Current ChatGPT-produced files are UTF-8, self-contained HTML.
        String raw = new String(data, StandardCharsets.UTF_8);
        raw = unpackOriginalSound(raw);
        // Older interactive HTML lessons sometimes embed a 14+ MB MP3 as
        // data:audio/... in an <audio src="..."> element. We use native TTS,
        // so remove only that embedded source, keeping the lesson untouched.
        // This prevents large HTML payloads from exhausting WebView memory.
        // Large original recording is extracted above for native MediaPlayer.
        // The HTML stays lightweight, and Android owns playback in background.
        // Historical Chinese lessons call new NoSleep(). Their remote CDN
        // is intentionally blocked by the offline reader. Native Android
        // TTS owns the wake lock, so a harmless compatibility shim suffices.
        String compatibility = "<script>window.NoSleep=window.NoSleep||function(){this.enable=function(){};this.disable=function(){}};</script>";
        String injection = compatibility + "<script>" + asset("reader-bridge.js") + "</script>";
        Matcher m = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE).matcher(raw);
        String ready = m.find() ? raw.substring(0, m.end()) + injection + raw.substring(m.end()) : injection + raw;
        filename.setText("📄 " + currentTitle);
        showSourceCount();
        status.setText("Sẵn sàng · " + currentTitle);
        // Virtual HTTPS origin permits localStorage but no network/filesystem privileges.
        web.loadDataWithBaseURL("https://offline-tts.local/lesson.html", ready, "text/html", "UTF-8", null);
    }
    private void callJs(String javascript) {
        if (web != null) web.evaluateJavascript(javascript, null);
    }
    private void sendAction(String action) {
        startService(new Intent(this, TtsBackgroundService.class).setAction(action));
    }
    private void startSpeaking(Intent i) {
        // Called only after a user interaction with the visible app.
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }
    private final class BrowserBridge {
        @JavascriptInterface public boolean hasEmbeddedAudio() {
            synchronized (extractedAudio) { return preferOriginal && !extractedAudio.isEmpty(); }
        }
        @JavascriptInterface public int originalAudioCount() {
            synchronized (extractedAudio) { return extractedAudio.size(); }
        }
        @JavascriptInterface public void playOriginal(int fileIndex, String cues, int from,
                    boolean one, String chapter, boolean repeatOne, boolean repeatAll) {
            if (cues == null || cues.length() > 300_000) return;
            File file;
            synchronized (extractedAudio) {
                if (fileIndex < 0 || fileIndex >= extractedAudio.size()) return;
                file = extractedAudio.get(fileIndex);
            }
            Intent intent = new Intent(MainActivity.this, TtsBackgroundService.class)
                .setAction(TtsBackgroundService.ORIGINAL);
            intent.putExtra("file", file.getAbsolutePath());
            intent.putExtra("cues", cues);
            intent.putExtra("index", from);
            intent.putExtra("single", one);
            intent.putExtra("title", chapter == null ? currentTitle : chapter);
            intent.putExtra("repeatOne", repeatOne);
            intent.putExtra("repeatAll", repeatAll);
            intent.putExtra("rate", 1.0f); // Recorded audio must sound natural.
            runOnUiThread(() -> startSpeaking(intent));
        }
        @JavascriptInterface public void seekOriginalMs(int absoluteMs) {
            Intent i = new Intent(MainActivity.this, TtsBackgroundService.class)
                .setAction(TtsBackgroundService.SEEK_ORIGINAL);
            i.putExtra("absoluteMs", Math.max(0, absoluteMs));
            runOnUiThread(() -> startService(i));
        }
        @JavascriptInterface public void jumpOriginalMs(int relativeMs) {
            Intent i = new Intent(MainActivity.this, TtsBackgroundService.class)
                .setAction(TtsBackgroundService.JUMP_ORIGINAL);
            i.putExtra("relativeMs", Math.max(-60000, Math.min(60000, relativeMs)));
            runOnUiThread(() -> startService(i));
        }
        @JavascriptInterface public void queue(String strings, int from, boolean one,
                                               String chapter, boolean loopOne, boolean loopBook) {
            if (strings == null || strings.length() > 700_000) return;
            Intent i = new Intent(MainActivity.this, TtsBackgroundService.class).setAction(TtsBackgroundService.START);
            i.putExtra("texts", strings);
            i.putExtra("index", from);
            i.putExtra("single", one);
            i.putExtra("title", chapter == null ? currentTitle : chapter);
            i.putExtra("repeatOne", loopOne);
            i.putExtra("repeatAll", loopBook);
            i.putExtra("rate", rate);
            i.putExtra("voice", selectedVoice);
            runOnUiThread(() -> startSpeaking(i));
        }
        @JavascriptInterface public void say(String message) {
            if (message == null || message.isEmpty() || message.length() > 4000) return;
            Intent i = new Intent(MainActivity.this, TtsBackgroundService.class).setAction(TtsBackgroundService.SAY);
            i.putExtra("text", message); i.putExtra("voice", selectedVoice); i.putExtra("rate", rate);
            runOnUiThread(() -> startSpeaking(i));
        }
        @JavascriptInterface public void repeats(boolean one, boolean all) {
            Intent i = new Intent(MainActivity.this, TtsBackgroundService.class).setAction(TtsBackgroundService.REPEATS);
            i.putExtra("repeatOne", one); i.putExtra("repeatAll", all);
            runOnUiThread(() -> startService(i));
        }
        @JavascriptInterface public void setSpeed(double value) {
            runOnUiThread(() -> {
                rate = Math.max(.55f, Math.min(1.6f, (float) value));
                getSharedPreferences("reader", MODE_PRIVATE).edit().putFloat("rate", rate).apply();
                speedButton.setText(String.format(Locale.ROOT, "⏱ %.2f×", rate));
                if (tts != null) tts.updateRate(rate);
            });
        }
        @JavascriptInterface public void pause() { runOnUiThread(() -> sendAction(TtsBackgroundService.PAUSE)); }
        @JavascriptInterface public void resume() { runOnUiThread(() -> sendAction(TtsBackgroundService.RESUME)); }
        @JavascriptInterface public void stop() { runOnUiThread(() -> sendAction(TtsBackgroundService.STOP)); }
    }

    @Override public void onVoices(JSONArray voices) { runOnUiThread(this::showVoiceCaption); }
    @Override public void onEvent(JSONObject event) {
        runOnUiThread(() -> {
            servicePaused = event.optBoolean("paused");
            servicePlaying = event.optBoolean("playing");
            int i = event.optInt("index") + 1;
            int n = event.optInt("total");
            String type = event.optString("type");
            if (status != null) status.setText(type.equals("error") ? event.optString("message") :
                (type.equals("end") ? "Đã đọc xong" :
                 (servicePaused ? "Tạm dừng" : servicePlaying ?
                    (event.optString("mode").equals("original") ? "🎧 Đang phát tiếng gốc" : "🎙 Đang đọc TTS") : "Sẵn sàng")
                 + (n > 0 ? " · Câu " + i + "/" + n : "")));
            if (pauseButton != null) pauseButton.setText(servicePaused ? "▶ Tiếp tục" : "⏸ Tạm dừng");
            callJs("window.__NativeReader&&window.__NativeReader.onNative(JSON.parse(" +
                JSONObject.quote(event.toString()) + ")); ");
        });
    }
}
