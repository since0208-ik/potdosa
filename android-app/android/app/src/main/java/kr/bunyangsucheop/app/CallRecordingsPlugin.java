package kr.bunyangsucheop.app;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Base64;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * 갤럭시 통화 녹음 파일(Recordings/Call 폴더)을 찾아 웹 화면에 넘겨주는 플러그인.
 * 손님 번호와 맞는지 고르는 일은 웹 화면(index.html)이 한다.
 */
@CapacitorPlugin(
    name = "CallRecordings",
    permissions = {
        @Permission(alias = "audio", strings = { Manifest.permission.READ_MEDIA_AUDIO }),
        @Permission(alias = "storage", strings = { Manifest.permission.READ_EXTERNAL_STORAGE })
    }
)
public class CallRecordingsPlugin extends Plugin {

    private static final long MAX_BYTES = 12L * 1024 * 1024;

    private String alias() {
        return Build.VERSION.SDK_INT >= 33 ? "audio" : "storage";
    }

    private boolean granted() {
        return getPermissionState(alias()) == PermissionState.GRANTED;
    }

    @PluginMethod
    public void checkAccess(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", granted());
        call.resolve(r);
    }

    @PluginMethod
    public void requestAccess(PluginCall call) {
        if (granted()) { checkAccess(call); return; }
        requestPermissionForAlias(alias(), call, "accessCallback");
    }

    @PermissionCallback
    private void accessCallback(PluginCall call) {
        checkAccess(call);
    }

    @PluginMethod
    public void list(PluginCall call) {
        if (!granted()) { call.reject("권한이 없어요", "not_granted"); return; }
        long since = call.getLong("since", 0L);
        Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        boolean q = Build.VERSION.SDK_INT >= 29;
        String pathCol = q ? MediaStore.Audio.Media.RELATIVE_PATH : MediaStore.Audio.Media.DATA;
        String[] proj = {
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            pathCol
        };
        String sel = MediaStore.Audio.Media.DATE_ADDED + " > ?";
        String[] args = { String.valueOf(since / 1000) };
        JSArray items = new JSArray();
        ContentResolver cr = getContext().getContentResolver();
        try (Cursor c = cr.query(uri, proj, sel, args, MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
            if (c != null) {
                int n = 0;
                while (c.moveToNext() && n < 60) {
                    String name = c.getString(1);
                    String path = c.getString(6);
                    if (!looksLikeCall(name, path)) continue;
                    JSObject o = new JSObject();
                    o.put("id", String.valueOf(c.getLong(0)));
                    o.put("name", name);
                    o.put("date", c.getLong(2) * 1000L);
                    o.put("duration", c.getLong(3));
                    o.put("size", c.getLong(4));
                    o.put("mime", c.getString(5));
                    items.put(o);
                    n++;
                }
            }
        } catch (Exception e) {
            call.reject("녹음 목록을 못 읽었어요: " + e.getMessage());
            return;
        }
        JSObject r = new JSObject();
        r.put("items", items);
        call.resolve(r);
    }

    private static boolean looksLikeCall(String name, String path) {
        String p = path == null ? "" : path.toLowerCase();
        String nm = name == null ? "" : name.toLowerCase();
        return p.contains("/call") || p.contains("call/") || p.contains("통화")
            || nm.startsWith("통화 녹음") || nm.startsWith("call recording") || nm.startsWith("통화녹음");
    }

    @PluginMethod
    public void read(PluginCall call) {
        if (!granted()) { call.reject("권한이 없어요", "not_granted"); return; }
        String id = call.getString("id");
        if (id == null) { call.reject("id가 없어요"); return; }
        getBridge().execute(() -> {
            Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id));
            try (InputStream in = getContext().getContentResolver().openInputStream(u)) {
                if (in == null) { call.reject("파일을 못 열었어요"); return; }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int k; long total = 0;
                while ((k = in.read(buf)) != -1) {
                    total += k;
                    if (total > MAX_BYTES) { call.reject("파일이 너무 커요", "too_big"); return; }
                    out.write(buf, 0, k);
                }
                JSObject r = new JSObject();
                r.put("data", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP));
                call.resolve(r);
            } catch (Exception e) {
                call.reject("파일을 못 읽었어요: " + e.getMessage());
            }
        });
    }
}
