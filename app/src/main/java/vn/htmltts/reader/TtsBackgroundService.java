package vn.htmltts.reader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;

/** Native queue: the next sentence is scheduled by Android, not WebView JS. */
public final class TtsBackgroundService extends Service {
    static final String START = "vn.htmltts.reader.START";
    static final String ORIGINAL = "vn.htmltts.reader.PLAY_ORIGINAL";
    static final String SEEK_ORIGINAL = "vn.htmltts.reader.SEEK_ORIGINAL";
    static final String JUMP_ORIGINAL = "vn.htmltts.reader.JUMP_ORIGINAL";
    static final String SAY = "vn.htmltts.reader.SAY";
    static final String PAUSE = "vn.htmltts.reader.PAUSE";
    static final String RESUME = "vn.htmltts.reader.RESUME";
    static final String STOP = "vn.htmltts.reader.STOP";
    static final String NEXT = "vn.htmltts.reader.NEXT";
    static final String PREVIOUS = "vn.htmltts.reader.PREVIOUS";
    static final String REPEATS = "vn.htmltts.reader.REPEATS";
    private static final String CHANNEL = "tts_audio_playback";
    private static final int NOTICE = 6122;

    interface Listener { void onVoices(JSONArray voices); void onEvent(JSONObject update); }
    final class LocalBinder extends Binder { TtsBackgroundService get() { return TtsBackgroundService.this; } }
    private final LocalBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<String> sentences = new ArrayList<>();
    private TextToSpeech engine;
    private Listener listener;
    private PowerManager.WakeLock cpuLock;
    private boolean ready, playing, paused, single, repeatOne, repeatAll, foreground;
    private String voiceId = "", utteranceId = "", title = "Tài liệu HTML";
    private float speed = .90f;
    private Locale automaticLanguage = Locale.US;
    private int index, generation, errors;
    private MediaPlayer originalPlayer;
    private boolean originalMode, originalReady;
    private int originalDuration, originalPosition;
    private final ArrayList<Integer> cueStarts = new ArrayList<>();
    private final ArrayList<Integer> cueEnds = new ArrayList<>();
    private final Runnable mediaClock = new Runnable() {
        @Override public void run() {
            if (!originalMode || originalPlayer == null || !playing || paused || !originalReady) return;
            try {
                originalPosition = originalPlayer.getCurrentPosition();
                int next = index;
                for (int i = 0; i < cueStarts.size(); i++) {
                    int start = cueStarts.get(i);
                    if (start >= 0 && start <= originalPosition + 120) next = i;
                }
                if (next != index && !single && !repeatOne) {
                    index = next;
                    publish("position", "");
                    refreshNotification();
                }
                if (index < cueEnds.size() && cueEnds.get(index) > 0
                    && originalPosition >= cueEnds.get(index) - 70) {
                    if (repeatOne) {
                        seekOriginalTo(index);
                    } else if (single) {
                        finish();
                        return;
                    }
                }
                publish("media_progress", "");
                main.postDelayed(this, 450);
            } catch (Exception ex) {
                publish("error", "Không thể phát tiếp âm thanh gốc: " + ex.getMessage());
                stopPlayback();
            }
        }
    };


    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Nghe bài bằng giọng Android", NotificationManager.IMPORTANCE_LOW));
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        cpuLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HTMLTTS:BackgroundReader");
        cpuLock.setReferenceCounted(false);
        voiceId = getSharedPreferences("reader", MODE_PRIVATE).getString("voice", "");
        engine = new TextToSpeech(this, result -> main.post(() -> {
            ready = result == TextToSpeech.SUCCESS;
            if (!ready) { if (!originalMode) { publish("error", "Bộ TTS Android không khởi tạo được."); stopPlayback(); } return; }
            engine.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            selectVoice(voiceId);
            engine.setSpeechRate(speed);
            engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { main.post(() -> {
                    if (id.equals(utteranceId) && playing) publish("position", "");
                }); }
                @Override public void onDone(String id) { main.post(() -> completed(id)); }
                @Override public void onError(String id) { main.post(() -> failed(id)); }
            });
            if (listener != null) listener.onVoices(availableVoices());
            if (playing && !paused) sayCurrent();
        }));
    }

    @Override public IBinder onBind(Intent intent) { return binder; }
    void listen(Listener l) {
        listener = l;
        if (l != null) { l.onVoices(availableVoices()); l.onEvent(snapshot("snapshot", "")); }
    }

    JSONArray availableVoices() {
        JSONArray result = new JSONArray();
        if (!ready || engine == null) return result;
        Set<Voice> set = engine.getVoices();
        if (set == null) return result;
        ArrayList<Voice> names = new ArrayList<>();
        for (Voice v : set) {
            if (v.getLocale() == null) continue;
            String lang = v.getLocale().getLanguage().toLowerCase(Locale.ROOT);
            if (lang.equals("en") || lang.equals("zh") || lang.equals("vi")) names.add(v);
        }
        names.sort(Comparator.comparing(Voice::getName));
        for (Voice v : names) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", v.getName());
                item.put("name", v.getName());
                item.put("lang", v.getLocale().toLanguageTag());
                item.put("network", v.isNetworkConnectionRequired());
                result.put(item);
            } catch (Exception ignored) { }
        }
        return result;
    }

    void selectVoice(String id) {
        voiceId = id == null ? "" : id;
        if (!ready || engine == null) return;
        if (!voiceId.isEmpty()) {
            Set<Voice> all = engine.getVoices();
            if (all != null) for (Voice v : all) if (v.getName().equals(voiceId)) {
                engine.setVoice(v); return;
            }
        }
        engine.setLanguage(Locale.US);
        automaticLanguage = Locale.US;
    }

    // Select the Android Chinese engine automatically for Hanzi text
    // when the user has not explicitly chosen a voice. Do not alter
    // a deliberate voice selection in the Android toolbar.
    private void adaptLanguageForText(String text) {
        if (engine == null || !ready || !voiceId.isEmpty()) return;
        boolean hasHanzi = false;
        for (int offset = 0; offset < text.length();) {
            int ch = text.codePointAt(offset);
            if ((ch >= 0x3400 && ch <= 0x9FFF) || (ch >= 0x20000 && ch <= 0x2FA1F)) {
                hasHanzi = true; break;
            }
            offset += Character.charCount(ch);
        }
        Locale desired = hasHanzi ? Locale.SIMPLIFIED_CHINESE : Locale.US;
        if (!automaticLanguage.equals(desired)) {
            int result = engine.setLanguage(desired);
            if (result >= TextToSpeech.LANG_AVAILABLE) automaticLanguage = desired;
        }
    }

    void updateRate(float value) {
        speed = Math.max(.55f, Math.min(1.6f, value));
        if (ready && engine != null) engine.setSpeechRate(speed);
        if (originalReady && originalPlayer != null) {
            try { originalPlayer.setPlaybackParams(new PlaybackParams().setSpeed(speed)); }
            catch (Exception ignored) {}
        }
    }

    private void lockCpu() {
        if (cpuLock != null && !cpuLock.isHeld()) cpuLock.acquire();
    }
    private void unlockCpu() {
        if (cpuLock != null && cpuLock.isHeld()) cpuLock.release();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ORIGINAL.equals(action)) {
            startOriginal(intent);
            return START_NOT_STICKY;
        }
        if (START.equals(action) || SAY.equals(action)) {
            releaseOriginal();
            originalMode = false;
            // Invoked while Activity is visible; foreground is entered synchronously.
            enterForeground();
            generation++;
            if (engine != null) engine.stop();
            sentences.clear();
            errors = 0;
            if (SAY.equals(action)) {
                String text = intent.getStringExtra("text");
                if (text != null && !text.isBlank()) sentences.add(text);
                index = 0; single = true;
                repeatOne = false; repeatAll = false;
                title = "Phát âm từ / câu";
            } else {
                title = intent.getStringExtra("title") == null ? "Bài học HTML" : intent.getStringExtra("title");
                try {
                    JSONArray array = new JSONArray(intent.getStringExtra("texts"));
                    if (array.length() > 3000) throw new IllegalArgumentException("Quá nhiều câu");
                    for (int j = 0; j < array.length(); j++) {
                        String s = array.optString(j, "").trim();
                        if (!s.isEmpty()) sentences.add(s);
                    }
                } catch (Exception e) { publish("error", "Không đọc được danh sách câu."); stopPlayback(); return START_NOT_STICKY; }
                index = intent.getIntExtra("index", 0);
                single = intent.getBooleanExtra("single", false);
                repeatOne = intent.getBooleanExtra("repeatOne", false);
                repeatAll = intent.getBooleanExtra("repeatAll", false);
            }
            index = Math.max(0, Math.min(index, Math.max(0, sentences.size()-1)));
            updateRate(intent.getFloatExtra("rate", .9f));
            selectVoice(intent.getStringExtra("voice"));
            playing = !sentences.isEmpty(); paused = false;
            if (!playing) { stopPlayback(); return START_NOT_STICKY; }
            lockCpu(); refreshNotification(); publish("position", "");
            if (ready) sayCurrent();
            return START_NOT_STICKY;
        }
        switch (action) {
            case SEEK_ORIGINAL:
            case JUMP_ORIGINAL:
                if (originalMode && originalReady && originalPlayer != null) {
                    try {
                        int desired = SEEK_ORIGINAL.equals(action) ?
                            intent.getIntExtra("absoluteMs", 0) :
                            originalPlayer.getCurrentPosition() + intent.getIntExtra("relativeMs", 0);
                        desired = Math.max(0, Math.min(originalDuration, desired));
                        originalPlayer.seekTo(desired);
                        originalPosition = desired;
                        for (int i = 0; i < cueStarts.size(); i++) {
                            if (cueStarts.get(i) >= 0 && cueStarts.get(i) <= desired + 120) index = i;
                        }
                        refreshNotification(); publish("position", "");
                    } catch (Exception ignored) {}
                }
                break;
            case REPEATS:
                repeatOne = intent.getBooleanExtra("repeatOne", false);
                repeatAll = intent.getBooleanExtra("repeatAll", false);
                break;
            case PAUSE:
                if (playing) {
                    paused = true; playing = false; generation++;
                    if (originalMode) {
                        if (originalPlayer != null && originalReady) {
                            try { originalPlayer.pause(); originalPosition = originalPlayer.getCurrentPosition(); } catch (Exception ignored) {}
                        }
                    } else if (engine != null) engine.stop();
                    unlockCpu(); refreshNotification(); publish("pause", "");
                }
                break;
            case RESUME:
                if (paused && (originalMode || !sentences.isEmpty())) {
                    paused = false; playing = true; generation++; lockCpu();
                    if (originalMode) {
                        if (originalPlayer != null && originalReady) {
                            try { originalPlayer.start(); main.removeCallbacks(mediaClock); main.post(mediaClock); } catch (Exception ignored) {}
                        }
                    } else if (ready) sayCurrent();
                    refreshNotification(); publish("position", "");
                }
                break;
            case NEXT:
            case PREVIOUS:
                if (originalMode && originalPlayer != null) {
                    if (!cueStarts.isEmpty() && cueStarts.stream().anyMatch(t -> t >= 0)) {
                        index = Math.max(0, Math.min(cueStarts.size()-1, index + (NEXT.equals(action) ? 1 : -1)));
                        seekOriginalTo(index);
                    } else if (originalReady) {
                        int delta = NEXT.equals(action) ? 15000 : -15000;
                        int nextMs = Math.max(0, Math.min(originalDuration, originalPlayer.getCurrentPosition() + delta));
                        originalPlayer.seekTo(nextMs);
                        originalPosition = nextMs;
                    }
                    paused = false; playing = true; lockCpu();
                    if (originalReady) { originalPlayer.start(); main.removeCallbacks(mediaClock); main.post(mediaClock); }
                    refreshNotification(); publish("position", "");
                } else if (!sentences.isEmpty()) {
                    index = Math.max(0, Math.min(sentences.size()-1, index + (NEXT.equals(action) ? 1 : -1)));
                    generation++;
                    if (engine != null) engine.stop();
                    paused = false; playing = true; lockCpu();
                    if (ready) sayCurrent();
                    refreshNotification(); publish("position", "");
                }
                break;
            case STOP: stopPlayback(); break;
            default: break;
        }
        return START_NOT_STICKY;
    }

    private void startOriginal(Intent intent) {
        // The caller selects only media extracted into private internal storage.
        String path = intent.getStringExtra("file");
        File source = path == null ? null : new File(path);
        try {
            if (source == null || !source.isFile() || !source.getCanonicalPath().startsWith(
                getFilesDir().getCanonicalPath() + File.separator))
                throw new IllegalArgumentException("Tệp âm thanh không hợp lệ");
        } catch (Exception e) {
            publish("error", "Không tìm thấy âm thanh gốc hợp lệ.");
            return;
        }
        enterForeground();
        if (engine != null) engine.stop();
        releaseOriginal();
        originalMode = true;
        originalPosition = 0; originalDuration = 0;
        cueStarts.clear(); cueEnds.clear(); sentences.clear();
        try {
            JSONArray cues = new JSONArray(intent.getStringExtra("cues"));
            if (cues.length() > 3000) throw new IllegalArgumentException("Quá nhiều mục");
            for (int i = 0; i < cues.length(); i++) {
                JSONObject cue = cues.optJSONObject(i);
                cueStarts.add(cue == null ? -1 : cue.optInt("start", -1));
                cueEnds.add(cue == null ? -1 : cue.optInt("end", -1));
            }
        } catch (Exception ignored) {}
        index = Math.max(0, Math.min(intent.getIntExtra("index", 0), Math.max(0, cueStarts.size()-1)));
        title = intent.getStringExtra("title") == null ? "Bản ghi âm gốc" : intent.getStringExtra("title");
        repeatOne = intent.getBooleanExtra("repeatOne", false);
        repeatAll = intent.getBooleanExtra("repeatAll", false);
        single = intent.getBooleanExtra("single", false);
        speed = Math.max(.55f, Math.min(1.6f, intent.getFloatExtra("rate", 1f)));
        playing = true; paused = false; lockCpu(); refreshNotification(); publish("position", "");
        try {
            originalPlayer = new MediaPlayer();
            originalPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            originalPlayer.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            originalPlayer.setDataSource(source.getAbsolutePath());
            originalPlayer.setOnPreparedListener(mp -> {
                if (!originalMode || mp != originalPlayer) return;
                originalReady = true;
                originalDuration = Math.max(0, mp.getDuration());
                if (index < cueStarts.size() && cueStarts.get(index) >= 0)
                    seekOriginalTo(index);
                try {
                    if (Math.abs(speed - 1f) > .01f)
                        mp.setPlaybackParams(new PlaybackParams().setSpeed(speed));
                    if (playing && !paused) mp.start();
                    main.removeCallbacks(mediaClock);
                    main.post(mediaClock);
                    publish("position", "");
                } catch (Exception ex) {
                    publish("error", "Giải mã âm thanh gốc thất bại: " + ex.getMessage());
                    stopPlayback();
                }
            });
            originalPlayer.setOnCompletionListener(mp -> {
                if (!originalMode || mp != originalPlayer) return;
                if (repeatAll || repeatOne) {
                    int restart = repeatOne ? index : 0;
                    seekOriginalTo(restart);
                    mp.start(); main.removeCallbacks(mediaClock); main.post(mediaClock);
                } else finish();
            });
            originalPlayer.setOnErrorListener((mp, what, extra) -> {
                publish("error", "Android không hỗ trợ định dạng âm thanh gốc này.");
                stopPlayback(); return true;
            });
            originalPlayer.prepareAsync();
        } catch (Exception e) {
            publish("error", "Không mở được bản ghi âm gốc: " + e.getMessage());
            stopPlayback();
        }
    }
    private void seekOriginalTo(int target) {
        if (!originalReady || originalPlayer == null) return;
        if (target < 0 || target >= cueStarts.size()) return;
        int ms = cueStarts.get(target);
        if (ms < 0) return;
        originalPosition = Math.min(ms, originalDuration);
        originalPlayer.seekTo(originalPosition);
    }
    private void releaseOriginal() {
        main.removeCallbacks(mediaClock);
        originalReady = false;
        if (originalPlayer != null) {
            try { originalPlayer.reset(); originalPlayer.release(); } catch (Exception ignored) {}
            originalPlayer = null;
        }
    }

    private void sayCurrent() {
        if (!ready || engine == null || !playing || paused || sentences.isEmpty()) return;
        if (index < 0 || index >= sentences.size()) { finish(); return; }
        String text = sentences.get(index);
        if (text.length() > TextToSpeech.getMaxSpeechInputLength())
            text = text.substring(0, TextToSpeech.getMaxSpeechInputLength());
        utteranceId = generation + ":" + index;
        adaptLanguageForText(text);
        engine.setSpeechRate(speed);
        publish("position", "");
        int res = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId);
        if (res != TextToSpeech.SUCCESS) failed(utteranceId);
    }
    private void completed(String id) {
        if (!id.equals(utteranceId) || !playing || paused || sentences.isEmpty()) return;
        errors = 0;
        if (single) {
            if (repeatOne) { generation++; sayCurrent(); } else finish();
            return;
        }
        if (repeatOne) { generation++; sayCurrent(); return; }
        index++;
        if (index >= sentences.size()) {
            if (repeatAll) index = 0;
            else { finish(); return; }
        }
        generation++; refreshNotification(); sayCurrent();
    }
    private void failed(String id) {
        if (!id.equals(utteranceId) || !playing) return;
        errors++;
        if (errors >= 3 || single) {
            publish("error", "Giọng TTS không đọc được. Hãy chọn lại giọng đã cài trong máy.");
            stopPlayback(); return;
        }
        if (index + 1 < sentences.size()) {
            index++; generation++; sayCurrent();
        } else finish();
    }
    private void finish() {
        playing = false; paused = false; unlockCpu(); publish("end", "");
        releaseOriginal(); originalMode = false;
        if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; }
        stopSelf();
    }
    private void stopPlayback() {
        generation++; playing = false; paused = false;
        if (engine != null) engine.stop();
        releaseOriginal(); originalMode = false;
        unlockCpu(); publish("stop", "");
        if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; }
        stopSelf();
    }

    private JSONObject snapshot(String type, String message) {
        JSONObject data = new JSONObject();
        try {
            data.put("type", type); data.put("index", index);
            data.put("total", sentences.size()); data.put("single", single);
            data.put("playing", playing); data.put("paused", paused);
            data.put("mode", originalMode ? "original" : "tts");
            data.put("ms", originalPosition);
            data.put("durationMs", originalDuration);
            data.put("title", title); data.put("message", message);
        } catch (Exception ignored) { }
        return data;
    }
    private void publish(String type, String message) {
        if (listener != null) listener.onEvent(snapshot(type, message));
    }
    private PendingIntent serviceAction(String action, int code) {
        Intent i = new Intent(this, TtsBackgroundService.class).setAction(action);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("HTML TTS Nền · " + title)
            .setContentText(paused ? "Tạm dừng" : originalMode ? "Đang phát tiếng gốc · khóa màn hình vẫn nghe" :
                (single ? "Đang phát âm" : "Đang đọc câu " + (index+1) + "/" + sentences.size()))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 50, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        b.addAction(new Notification.Action.Builder(paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
            paused ? "Tiếp tục" : "Tạm dừng", serviceAction(paused ? RESUME : PAUSE, 51)).build());
        b.addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next,
            "Câu sau", serviceAction(NEXT, 52)).build());
        b.addAction(new Notification.Action.Builder(android.R.drawable.ic_delete,
            "Dừng", serviceAction(STOP, 53)).build());
        return b.build();
    }
    private void enterForeground() {
        if (!foreground) { startForeground(NOTICE, buildNotification()); foreground = true; }
        else refreshNotification();
    }
    private void refreshNotification() {
        if (foreground) ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTICE, buildNotification());
    }
    @Override public void onDestroy() {
        unlockCpu();
        releaseOriginal();
        if (engine != null) { engine.stop(); engine.shutdown(); engine = null; }
        super.onDestroy();
    }
}
