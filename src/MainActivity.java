package com.example.kirimfile;

import android.app.Activity;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int PORT = 8080;

    private static final String PAGE =
        "<!DOCTYPE html><html><head><meta charset='utf-8'>"
        + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
        + "<title>Kirim File</title>"
        + "<style>body{font-family:sans-serif;max-width:480px;margin:20px auto;padding:0 12px}"
        + "button{font-size:18px;padding:12px;width:100%;margin:10px 0}"
        + ".r{margin:8px 0;word-break:break-all}progress{width:100%}</style></head><body>"
        + "<h2>Kirim file ke HP ini</h2>"
        + "<input type='file' id='f' multiple style='width:100%;font-size:16px'>"
        + "<button id='b'>Kirim</button><div id='log'></div>"
        + "<script>"
        + "var f=document.getElementById('f'),b=document.getElementById('b'),log=document.getElementById('log');"
        + "b.onclick=function(){var fs=f.files;if(!fs.length){alert('Pilih file dulu');return;}"
        + "b.disabled=true;var i=0;"
        + "(function next(){if(i>=fs.length){b.disabled=false;return;}"
        + "var file=fs[i++];var d=document.createElement('div');d.className='r';"
        + "d.appendChild(document.createTextNode(file.name+' '));"
        + "var p=document.createElement('progress');p.max=100;p.value=0;d.appendChild(p);log.appendChild(d);"
        + "var x=new XMLHttpRequest();x.open('PUT','/upload?name='+encodeURIComponent(file.name));"
        + "x.upload.onprogress=function(e){if(e.lengthComputable)p.value=e.loaded*100/e.total;};"
        + "x.onload=function(){d.textContent=file.name+(x.status==200?' - TERKIRIM':' - GAGAL');next();};"
        + "x.onerror=function(){d.textContent=file.name+' - GAGAL';next();};"
        + "x.send(file);})();};"
        + "</script></body></html>";

    private ServerSocket server;
    private volatile boolean running;
    private volatile boolean useSd;
    private SharedPreferences prefs;
    private TextView addr;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        prefs = getSharedPreferences("kirimfile", MODE_PRIVATE);
        useSd = prefs.getBoolean("sd", true);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 48, 32, 32);

        TextView t = new TextView(this);
        t.setText("Buka alamat ini di browser HP pengirim:");
        t.setTextSize(18);

        addr = new TextView(this);
        addr.setTextSize(26);
        addr.setPadding(0, 24, 0, 24);

        TextView lbl = new TextView(this);
        lbl.setText("Simpan file ke:");
        lbl.setTextSize(16);

        RadioGroup rg = new RadioGroup(this);
        RadioButton rSd = new RadioButton(this);
        rSd.setId(101);
        if (sdDir(Environment.DIRECTORY_MUSIC) != null) {
            rSd.setText("SD card");
        } else {
            rSd.setText("SD card (tidak terdeteksi, otomatis ke memori HP)");
        }
        RadioButton rInt = new RadioButton(this);
        rInt.setId(102);
        rInt.setText("Memori HP");
        rg.addView(rSd);
        rg.addView(rInt);
        rg.check(useSd ? 101 : 102);
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup g, int id) {
                useSd = (id == 101);
                prefs.edit().putBoolean("sd", useSd).apply();
            }
        });

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, 24, 0, 0);
        status.setText("Menunggu file...");

        box.addView(t);
        box.addView(addr);
        box.addView(lbl);
        box.addView(rg);
        box.addView(status);
        setContentView(box);

        startServer();
    }

    @Override
    protected void onResume() {
        super.onResume();
        String ip = getIp();
        if (ip == null) {
            addr.setText("Belum tersambung WiFi.\nSambungkan WiFi, lalu buka ulang aplikasi.");
        } else {
            addr.setText("http://" + ip + ":" + PORT);
        }
    }

    @Override
    protected void onDestroy() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (Exception e) {
            // abaikan
        }
        super.onDestroy();
    }

    private void startServer() {
        running = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    server = new ServerSocket(PORT);
                    while (running) {
                        final Socket s = server.accept();
                        new Thread(new Runnable() {
                            public void run() {
                                handle(s);
                            }
                        }).start();
                    }
                } catch (Exception e) {
                    if (running) setStatus("Server berhenti: " + e.getMessage());
                }
            }
        }).start();
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 65536);
            OutputStream out = s.getOutputStream();

            String first = readLine(in);
            if (first == null) return;
            String[] p = first.split(" ");
            if (p.length < 2) return;
            String method = p[0];
            String path = p[1];

            long len = 0;
            String line;
            while ((line = readLine(in)) != null && line.length() > 0) {
                int i = line.indexOf(':');
                if (i > 0 && line.substring(0, i).trim().equalsIgnoreCase("content-length")) {
                    len = Long.parseLong(line.substring(i + 1).trim());
                }
            }

            if (method.equals("PUT") && path.startsWith("/upload")) {
                String name = queryName(path);
                File f = targetFile(name);
                FileOutputStream fo = new FileOutputStream(f);
                byte[] buf = new byte[65536];
                long left = len;
                try {
                    while (left > 0) {
                        int r = in.read(buf, 0, (int) Math.min((long) buf.length, left));
                        if (r < 0) break;
                        fo.write(buf, 0, r);
                        left -= r;
                    }
                } finally {
                    fo.close();
                }
                if (left == 0) {
                    MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, null, null);
                    setStatus("Diterima: " + f.getName() + "\nLokasi: " + f.getParent());
                    reply(out, 200, "text/plain", "OK".getBytes("UTF-8"));
                } else {
                    f.delete();
                    setStatus("Gagal: " + name);
                    reply(out, 400, "text/plain", "GAGAL".getBytes("UTF-8"));
                }
            } else {
                reply(out, 200, "text/html; charset=utf-8", PAGE.getBytes("UTF-8"));
            }
        } catch (Exception e) {
            setStatus("Error: " + e.getMessage());
        } finally {
            try {
                s.close();
            } catch (Exception e) {
                // abaikan
            }
        }
    }

    private String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') bo.write(c);
            if (bo.size() > 16384) break;
        }
        if (c == -1 && bo.size() == 0) return null;
        return bo.toString("UTF-8");
    }

    private String queryName(String path) throws Exception {
        String n = "file";
        int q = path.indexOf("name=");
        if (q >= 0) {
            n = path.substring(q + 5);
            int amp = n.indexOf('&');
            if (amp >= 0) n = n.substring(0, amp);
            n = URLDecoder.decode(n, "UTF-8");
        }
        n = new File(n.replace('\\', '/')).getName().trim();
        if (n.length() == 0 || n.equals(".") || n.equals("..")) n = "file";
        return n;
    }

    // Folder milik aplikasi di SD card (KitKat hanya mengizinkan folder ini).
    private File sdDir(String type) {
        try {
            File[] dirs = getExternalFilesDirs(type);
            if (dirs != null && dirs.length > 1 && dirs[1] != null) {
                File d = dirs[1];
                d.mkdirs();
                if (d.isDirectory() && d.canWrite()) return d;
            }
        } catch (Exception e) {
            // abaikan
        }
        return null;
    }

    private File targetFile(String name) {
        String lower = name.toLowerCase(Locale.US);
        boolean audio = lower.matches(".*\\.(mp3|m4a|aac|wav|ogg|flac|wma|amr|opus)$");
        String type = audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_DOWNLOADS;

        File dir = null;
        if (useSd) dir = sdDir(type);
        if (dir == null) {
            dir = Environment.getExternalStoragePublicDirectory(type);
            dir.mkdirs();
        }

        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        File f = new File(dir, name);
        int n = 1;
        while (f.exists()) {
            f = new File(dir, base + " (" + n + ")" + ext);
            n++;
        }
        return f;
    }

    private void reply(OutputStream out, int code, String type, byte[] body) throws Exception {
        String head = "HTTP/1.1 " + code + (code == 200 ? " OK" : " Error")
                + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private void setStatus(final String msg) {
        runOnUiThread(new Runnable() {
            public void run() {
                status.setText(msg);
            }
        });
    }

    private String getIp() {
        String fallback = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        if (ni.getName().startsWith("wlan")) return a.getHostAddress();
                        if (fallback == null) fallback = a.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            // abaikan
        }
        return fallback;
    }
}
