package kz.gorlo.game;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import java.util.Locale;
import java.util.UUID;

/**
 * Микрофон работает непрерывно (AudioRecord) и передаёт в игру только громкость.
 * Никакого распознавания речи — поэтому нет перезапусков и пиканья,
 * а игра понимает даже маленького ребёнка: засчитывается громкий звонкий крик.
 */
public class MainActivity extends Activity {
    private WebView web;
    private TextToSpeech tts;
    private boolean ttsReady;
    private volatile boolean running;
    private Thread micThread;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private void js(String s) {
        handler.post(() -> { if (web != null) web.evaluateJavascript(s, null); });
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        // Экран не гаснет всё время, пока приложение открыто
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        web = new WebView(this);
        web.setKeepScreenOn(true);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.loadUrl("file:///android_asset/index.html");

        tts = new TextToSpeech(this, status -> {
            ttsReady = status == TextToSpeech.SUCCESS && tts.setLanguage(new Locale("ru", "RU")) >= 0;
            if (ttsReady) tts.setPitch(1.3f);
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { js("window.ttsState&&ttsState(true)"); }
            @Override public void onDone(String id) { js("window.ttsState&&ttsState(false)"); }
            @Override public void onError(String id) { onDone(id); }
        });

        if (!hasMic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private class Bridge {
        @JavascriptInterface public void start() { }
        @JavascriptInterface public void stop() { }

        @JavascriptInterface
        public void say(String s) {
            handler.post(() -> {
                if (ttsReady) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString());
            });
        }
    }

    @SuppressLint("MissingPermission")
    private void startMic() {
        if (running || !hasMic()) return;
        running = true;
        micThread = new Thread(() -> {
            final int rate = 16000;
            final int chunk = rate / 20; // 50 мс
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord rec;
            try {
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, chunk * 4));
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    rec.release();
                    rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, chunk * 4));
                }
                rec.startRecording();
            } catch (Exception e) {
                running = false;
                return;
            }
            short[] buf = new short[chunk];
            while (running) {
                int n = rec.read(buf, 0, chunk);
                if (n <= 0) continue;
                double sum = 0;
                for (int i = 0; i < n; i++) { double v = buf[i] / 32768.0; sum += v * v; }
                double db = 10 * Math.log10(sum / n + 1e-10);
                js("window.micLevel&&micLevel(" + String.format(Locale.US, "%.1f", db) + ")");
            }
            try { rec.stop(); } catch (Exception ignored) {}
            rec.release();
        });
        micThread.start();
    }

    private void stopMic() {
        running = false;
        if (micThread != null) {
            try { micThread.join(500); } catch (InterruptedException ignored) {}
            micThread = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) startMic();
    }

    @Override protected void onResume() { super.onResume(); startMic(); }
    @Override protected void onPause() { stopMic(); if (tts != null) tts.stop(); super.onPause(); }

    @Override
    protected void onDestroy() {
        stopMic();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
