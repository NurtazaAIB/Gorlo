package kz.gorlo.game;
import android.app.Activity;
import android.os.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.speech.*;
import android.speech.tts.*;
import android.webkit.*;
import java.util.*;
public class MainActivity extends Activity {
 WebView web; SpeechRecognizer recognizer; TextToSpeech tts; boolean ready, active, listening, speaking; Handler handler=new Handler(Looper.getMainLooper());
 void js(String s){web.evaluateJavascript(s,null);}
 @Override public void onCreate(Bundle b){super.onCreate(b); getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); getWindow().getDecorView().setSystemUiVisibility(5894); web=new WebView(this); setContentView(web); web.getSettings().setJavaScriptEnabled(true); web.getSettings().setAllowFileAccess(false); web.addJavascriptInterface(new Bridge(),"Android"); web.loadUrl("file:///android_asset/index.html");
 tts=new TextToSpeech(this,status->{ready=status==TextToSpeech.SUCCESS && tts.setLanguage(new Locale("ru","RU"))>=0;});
 tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){public void onStart(String id){} public void onDone(String id){runOnUiThread(()->{speaking=false;listen();});} public void onError(String id){onDone(id);}});
 }
 class Bridge {
 @JavascriptInterface public void start(){runOnUiThread(()->{active=true;if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},1);else listen();});}
 @JavascriptInterface public void stop(){runOnUiThread(()->{active=false;cancel();});}
 @JavascriptInterface public void say(String s){runOnUiThread(()->{cancel(); if(ready){speaking=true; if(tts.speak(s,TextToSpeech.QUEUE_FLUSH,null,UUID.randomUUID().toString())==TextToSpeech.ERROR){speaking=false;listen();}}else listen();});}
 }
 void cancel(){if(recognizer!=null){recognizer.destroy();recognizer=null;}listening=false;}
 void listen(){if(!active||speaking||listening||checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return;
 if(!SpeechRecognizer.isRecognitionAvailable(this)){js("micStatus('Голос недоступен — используйте кнопки')");return;}
 cancel(); recognizer=SpeechRecognizer.createSpeechRecognizer(this); final SpeechRecognizer current=recognizer;
 recognizer.setRecognitionListener(new RecognitionListener(){
 public void onReadyForSpeech(Bundle b){if(current==recognizer)js("micStatus('Слушаю…')");}
 public void onBeginningOfSpeech(){} public void onRmsChanged(float f){} public void onBufferReceived(byte[] b){} public void onEndOfSpeech(){} public void onPartialResults(Bundle b){} public void onEvent(int i,Bundle b){}
 public void onError(int e){if(current!=recognizer)return;cancel();if(e==SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS){active=false;return;}handler.postDelayed(()->listen(),900);}
 public void onResults(Bundle b){if(current!=recognizer)return;ArrayList<String> a=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);cancel();if(a!=null&&!a.isEmpty())js("nativeHeard("+org.json.JSONObject.quote(a.get(0))+")");handler.postDelayed(()->listen(),600);}
 }); Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU");listening=true;recognizer.startListening(i);}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)listen();else js("micStatus('Микрофон отключён — используйте кнопки')");}
 @Override protected void onResume(){super.onResume();handler.postDelayed(()->listen(),500);}
 @Override protected void onPause(){super.onPause();cancel();if(tts!=null)tts.stop();speaking=false;}
 @Override protected void onDestroy(){active=false;cancel();handler.removeCallbacksAndMessages(null);if(tts!=null)tts.shutdown();super.onDestroy();}
}
