package ir.factoranbar.safirrojin;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * بی‌سیم پس‌زمینه برای اپلیکیشن سفیر روژین (پخش خودکار صدای مدیر حتی با صفحه قفل)
 */
public class PttWalkieTalkiePoller {
    private static final String TAG = "SafirPTT";
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    public static void pollOnce(Context ctx, String baseUrl, String trackCode) {
        if (ctx == null || baseUrl == null || trackCode == null || trackCode.trim().isEmpty()) return;
        if (!BUSY.compareAndSet(false, true)) return;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int mode = am.getMode();
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE) {
                    return; // وسط مکالمه تلفنی پخش نشود
                }
            }
            String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            String encCode = URLEncoder.encode(trackCode.trim(), "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(cleanBase + "/api/driver/ptt/pending?trackCode=" + encCode).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            if (conn.getResponseCode() != 200) {
                conn.disconnect();
                return;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            conn.disconnect();

            JSONObject json = new JSONObject(sb.toString());
            JSONArray items = json.optJSONArray("items");
            if (items == null || items.length() == 0) return;

            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String id = it.optString("id", "");
                String relUrl = it.optString("audioUrl", "");
                if (id.isEmpty() || relUrl.isEmpty()) continue;

                playBeep();
                playAudioBlocking(ctx, cleanBase + relUrl);
                ackPlayed(cleanBase, encCode, id);
            }
        } catch (Exception e) {
            Log.w(TAG, "pollOnce error: " + e.getMessage());
        } finally {
            BUSY.set(false);
        }
    }

    private static void playBeep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 95);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 180);
            Thread.sleep(220);
            tg.release();
        } catch (Exception ignored) {}
    }

    private static void playAudioBlocking(Context ctx, String audioUrl) {
        final Object lock = new Object();
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
            mp.setDataSource(ctx, android.net.Uri.parse(audioUrl));
            mp.setOnCompletionListener(player -> { synchronized (lock) { lock.notifyAll(); } });
            mp.setOnErrorListener((player, w, ex) -> { synchronized (lock) { lock.notifyAll(); } return true; });
            mp.prepare();
            mp.start();
            synchronized (lock) { lock.wait(65000); }
        } catch (Exception e) {
            Log.w(TAG, "playAudio error: " + e.getMessage());
        } finally {
            try { mp.release(); } catch (Exception ignored) {}
        }
    }

    private static void ackPlayed(String cleanBase, String encCode, String id) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(cleanBase + "/api/driver/ptt/ack?trackCode=" + encCode).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(5000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            byte[] payload = ("{\"id\":\"" + id + "\"}").getBytes("UTF-8");
            try (OutputStream os = c.getOutputStream()) { os.write(payload); }
            c.getResponseCode();
            c.disconnect();
        } catch (Exception ignored) {}
    }
}
