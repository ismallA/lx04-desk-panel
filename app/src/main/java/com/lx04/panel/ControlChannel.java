package com.lx04.panel;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 控制通道：TCP 17891，双向 JSON 行协议（一行一个 JSON 对象，UTF-8）。
 *
 * 音箱端是 ServerSocket，Mac 用 adb forward tcp:17891 tcp:17891 后连 127.0.0.1:17891。
 * 这样本机回环天然可信，不需要做鉴权 —— 和 LX04-BRIDGE 的思路一致。
 */
public class ControlChannel {

    public interface Listener {
        void onMessage(JSONObject msg);

        /** 回调运行在 socket 线程，实现里自己切回主线程。 */
        void onClientConnected(boolean connected);
    }

    private static final String TAG = "lx04.ctrl";

    private final int port;
    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private ServerSocket server;
    private Socket client;
    private PrintWriter writer;

    public ControlChannel(int port, Listener listener) {
        this.port = port;
        this.listener = listener;
    }

    public void start() {
        running.set(true);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "ctrl-accept");
        t.setDaemon(true);
        t.start();
    }

    public void stop() {
        running.set(false);
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    private void acceptLoop() {
        try {
            server = new ServerSocket(port, 16);
            Log.i(TAG, "listening on " + port);
            while (running.get()) {
                final Socket s = server.accept();
                synchronized (writeLock) {
                    if (client != null) {
                        try {
                            client.close();
                        } catch (IOException ignored) {
                        }
                    }
                    client = s;
                    writer = new PrintWriter(new BufferedWriter(
                            new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8)), true);
                }
                notifyClient(true);
                // 读循环放到独立线程：accept 线程一旦被 read 卡住，
                // 重连几次就会把 listen backlog 塞满，后续 connect 直接超时。
                Thread reader = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        readLoop(s);
                        boolean current;
                        synchronized (writeLock) {
                            current = (client == s);
                        }
                        if (current) notifyClient(false);
                    }
                }, "ctrl-read");
                reader.setDaemon(true);
                reader.start();
            }
        } catch (IOException e) {
            if (running.get()) Log.e(TAG, "accept failed", e);
        }
    }

    private void readLoop(Socket s) {
        try {
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                try {
                    listener.onMessage(new JSONObject(line));
                } catch (Exception e) {
                    Log.w(TAG, "bad json: " + line);
                }
            }
        } catch (IOException ignored) {
            // Mac 端断开，正常情况
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            synchronized (writeLock) {
                if (client == s) {
                    client = null;
                    writer = null;
                }
            }
        }
    }

    private final java.util.concurrent.ExecutorService sender =
            java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "ctrl-send");
                            t.setDaemon(true);
                            return t;
                        }
                    });

    /**
     * 线程安全且**不阻塞调用线程**：socket 写入统一丢到后台单线程队列。
     *
     * 不能在 UI 线程直接写 socket —— Android 8 的 StrictMode 会抛
     * NetworkOnMainThreadException 直接杀掉进程（真机点应用时就是这样崩的，
     * 假音箱测试走不到这条路径）。
     *
     * @return false 表示当前没有 Mac 连着（这个判断是同步的，UI 线程可安全调用）
     */
    public boolean send(JSONObject obj) {
        final String line = obj.toString();
        synchronized (writeLock) {
            if (writer == null) return false;
        }
        sender.execute(new Runnable() {
            @Override
            public void run() {
                synchronized (writeLock) {
                    if (writer == null) return;
                    writer.println(line);
                    writer.flush();
                }
            }
        });
        return true;
    }

    private void notifyClient(final boolean on) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                listener.onClientConnected(on);
            }
        }, "ctrl-notify");
        t.setDaemon(true);
        t.start();
    }
}
