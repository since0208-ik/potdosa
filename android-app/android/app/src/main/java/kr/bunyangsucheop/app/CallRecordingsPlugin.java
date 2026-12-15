package kr.bunyangsucheop.app;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.util.Base64;

import androidx.core.content.FileProvider;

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
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 분양수첩 앱 전용 기능: 갤럭시 통화 녹음 파일(Recordings/Call 폴더) 찾기·읽기, 백업·명함·달력 파일을 폰에 저장하기.
 * 손님 번호와 맞는지 고르는 일은 웹 화면(index.html)이 한다.
 */
@CapacitorPlugin(
    name = "CallRecordings",
    permissions = {
        @Permission(alias = "audio", strings = { Manifest.permission.READ_MEDIA_AUDIO }),
        @Permission(alias = "storage", strings = { Manifest.permission.READ_EXTERNAL_STORAGE }),
        @Permission(alias = "contacts", strings = { Manifest.permission.READ_CONTACTS })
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
                    o.put("path", path);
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

    /** 백업 JSON·명함 PNG·달력 ICS를 폰에 저장한다. 사진은 갤러리(Pictures/분양수첩), 나머지는 다운로드(Download/분양수첩). */
    @PluginMethod
    public void saveFile(PluginCall call) {
        String name = call.getString("name", "file");
        String mime = call.getString("mime", "application/octet-stream");
        String data = call.getString("data");
        boolean open = Boolean.TRUE.equals(call.getBoolean("open", false));
        if (data == null) { call.reject("내용이 없어요"); return; }
        getBridge().execute(() -> {
            try {
                byte[] bytes = Base64.decode(data, Base64.DEFAULT);
                boolean img = mime.startsWith("image/");
                Uri uri;
                ContentResolver cr = getContext().getContentResolver();
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, (img ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_DOWNLOADS) + "/분양수첩");
                    Uri col = img ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI : MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                    uri = cr.insert(col, v);
                    if (uri == null) { call.reject("저장 위치를 못 만들었어요"); return; }
                    try (OutputStream o = cr.openOutputStream(uri)) { o.write(bytes); }
                } else {
                    File dir = new File(getContext().getExternalFilesDir(null), "분양수첩");
                    dir.mkdirs();
                    File f = new File(dir, name);
                    try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
                    uri = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
                }
                if (open) {
                    try {
                        Intent it = new Intent(Intent.ACTION_VIEW);
                        it.setDataAndType(uri, mime);
                        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        getContext().startActivity(it);
                    } catch (Exception ignore) { }
                }
                JSObject r = new JSObject();
                r.put("ok", true);
                r.put("where", img ? "갤러리 > 분양수첩" : "내 파일 > 다운로드 > 분양수첩");
                call.resolve(r);
            } catch (Exception e) {
                call.reject("저장하지 못했어요: " + e.getMessage());
            }
        });
    }

    /** 점검용: 최근 30일 오디오 파일이 어느 폴더에 몇 개 있는지 (파일 이름은 보내지 않음). */
    @PluginMethod
    public void diag(PluginCall call) {
        JSObject r = new JSObject();
        r.put("sdk", Build.VERSION.SDK_INT);
        r.put("model", Build.MANUFACTURER + " " + Build.MODEL);
        r.put("granted", granted());
        if (!granted()) { call.resolve(r); return; }
        boolean q = Build.VERSION.SDK_INT >= 29;
        String pathCol = q ? MediaStore.Audio.Media.RELATIVE_PATH : MediaStore.Audio.Media.DATA;
        String[] proj = { pathCol, MediaStore.Audio.Media.DISPLAY_NAME };
        String sel = MediaStore.Audio.Media.DATE_ADDED + " > ?";
        String[] args = { String.valueOf(System.currentTimeMillis() / 1000 - 30L * 86400) };
        java.util.Map<String, Integer> folders = new java.util.TreeMap<>();
        int total = 0, calls = 0;
        try (Cursor c = getContext().getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, sel, args, null)) {
            if (c != null) while (c.moveToNext()) {
                String path = c.getString(0); if (path == null) path = "";
                if (!q) { int i = path.lastIndexOf('/'); path = i > 0 ? path.substring(0, i + 1) : path; }
                Integer v = folders.get(path); folders.put(path, v == null ? 1 : v + 1);
                total++;
                if (looksLikeCall(c.getString(1), path)) calls++;
            }
        } catch (Exception e) { r.put("error", e.getMessage()); }
        JSObject f = new JSObject();
        for (java.util.Map.Entry<String, Integer> e : folders.entrySet()) f.put(e.getKey(), e.getValue());
        r.put("total", total); r.put("calls", calls); r.put("folders", f);
        call.resolve(r);
    }

    @PluginMethod
    public void contactsAccess(PluginCall call) {
        if (getPermissionState("contacts") == PermissionState.GRANTED) { JSObject r = new JSObject(); r.put("granted", true); call.resolve(r); return; }
        requestPermissionForAlias("contacts", call, "contactsCallback");
    }

    @PermissionCallback
    private void contactsCallback(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", getPermissionState("contacts") == PermissionState.GRANTED);
        call.resolve(r);
    }

    /** 폰 연락처 이름·번호 목록. 손님으로 옮길 사람은 웹 화면에서 고른다. */
    @PluginMethod
    public void listContacts(PluginCall call) {
        if (getPermissionState("contacts") != PermissionState.GRANTED) { call.reject("권한이 없어요", "not_granted"); return; }
        getBridge().execute(() -> {
            JSArray items = new JSArray();
            String[] proj = { ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER };
            try (Cursor c = getContext().getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                if (c != null) while (c.moveToNext()) {
                    JSObject o = new JSObject();
                    o.put("name", c.getString(0));
                    o.put("phone", c.getString(1));
                    items.put(o);
                }
            } catch (Exception e) { call.reject("연락처를 못 읽었어요: " + e.getMessage()); return; }
            JSObject r = new JSObject();
            r.put("items", items);
            call.resolve(r);
        });
    }
}
