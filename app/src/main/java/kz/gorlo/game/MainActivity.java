package kz.gorlo.game;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;

/**
 * Микрофон слушает всё время, пока приложение на экране.
 * Android не умеет распознавать бесконечно, поэтому распознавание
 * сразу же перезапускается, а системный «пик» при перезапуске глушится.
 */
public class MainActivity extends Activity {
    private WebView web;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean ttsReady, resumed, listening, speaking, muted;
    private static final int[] BEEP_STREAMS = {
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM
    };

    private void js(String s) {
        handler.post(() -> { if (web != null) web.evaluateJavascript(s, null); });
    }

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        // Экран не гаснет, пока приложение открыто (сколько угодно, не только 15 минут)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);

        web = new WebView(this);
        web.setKeepScreenOn(true);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.loadUrl("file:///android_asset/index.html");

        tts = new TextToSpeech(this, status -> {
            ttsReady = status == TextToSpeech.SUCCESS && tts.setLanguage(new Locale("ru", "RU")) >= 0;
            if (ttsReady) tts.setPitch(1.3f);
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { handler.post(() -> { speaking = false; listen(); }); }
            @Override public void onError(String id) { onDone(id); }
        });

        if (!hasMic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    // --- глушим «пик» только на момент перезапуска микрофона ---
    private void mute() {
        if (muted || audio == null) return;
        muted = true;
        for (int s : BEEP_STREAMS) {
            try { audio.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0); } catch (Exception ignored) {}
        }
    }

    private void unmute() {
        if (!muted || audio == null) return;
        muted = false;
        for (int s : BEEP_STREAMS) {
            try { audio.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0); } catch (Exception ignored) {}
        }
    }

    private final Runnable unmuteLater = this::unmute;

    private class Bridge {
        // Старые вызовы из игры: микрофон и так всегда включён
        @JavascriptInterface public void start() { handler.post(MainActivity.this::listen); }
        @JavascriptInterface public void stop() { }

        @JavascriptInterface
        public void say(String s) {
            handler.post(() -> {
                if (!ttsReady) return;
                speaking = true;
                stopRecognizer();
                handler.removeCallbacks(unmuteLater);
                unmute();
                if (tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString()) == TextToSpeech.ERROR) {
                    speaking = false;
                    listen();
                }
            });
        }
    }

    private void ensureRecognizer() {
        if (recognizer != null) return;
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) {
                js("micStatus('Слушаю…')");
                handler.removeCallbacks(unmuteLater);
                handler.postDelayed(unmuteLater, 400);
            }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float f) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onEvent(int i, Bundle b) {}
            @Override public void onPartialResults(Bundle b) { send(b); }
            @Override public void onResults(Bundle b) {
                send(b);
                listening = false;
                listen(); // сразу слушаем дальше
            }
            @Override public void onError(int e) {
                listening = false;
                if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    js("micStatus('Микрофон отключён — используйте кнопки')");
                    return;
                }
                if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || e == SpeechRecognizer.ERROR_CLIENT) {
                    destroyRecognizer();
                    handler.postDelayed(MainActivity.this::listen, 300);
                } else {
                    listen(); // тишина/не расслышал — тут же продолжаем
                }
            }
        });
    }

    private void send(Bundle b) {
        ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (a != null && !a.isEmpty()) js("nativeHeard(" + JSONObject.quote(String.join(" ", a)) + ")");
    }

    private void listen() {
        if (!resumed || speaking || listening || !hasMic()) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("micStatus('Голос недоступен — используйте кнопки')");
            return;
        }
        ensureRecognizer();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30000L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10000L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10000L);
        mute();
        handler.removeCallbacks(unmuteLater);
        handler.postDelayed(unmuteLater, 1500); // страховка, если onReadyForSpeech не придёт
        listening = true;
        try {
            recognizer.startListening(i);
        } catch (Exception ex) {
            listening = false;
            destroyRecognizer();
            handler.postDelayed(this::listen, 500);
        }
    }

    private void stopRecognizer() {
        if (recognizer != null && listening) {
            try { recognizer.cancel(); } catch (Exception ignored) {}
        }
        listening = false;
    }

    private void destroyRecognizer() {
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        listening = false;
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) listen();
        else js("micStatus('Микрофон отключён — используйте кнопки')");
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.postDelayed(this::listen, 500);
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacksAndMessages(null);
        destroyRecognizer();
        unmute();
        if (tts != null) tts.stop();
        speaking = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyRecognizer();
        unmute();
        handler.removeCallbacksAndMessages(null);
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
