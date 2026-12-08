package com.lx04.panel;

import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 音频通道：TCP 17890，音箱 → Mac 的裸 PCM 流。
 *
 * 格式：PCM S16LE / 48000 Hz / 单声道，无帧头、无长度前缀。
 * Mac 端直接按 int16 小端读即可，调试时可以用 nc 接到文件再 ffplay 听。
 *
 * 之所以用裸流而不是 LX04-BRIDGE 那种 16 字节帧头，是因为这里只有一个用途、
 * 单向、点对点，裸流最容易排错：接 96 KB/s 就是 48k 单声道 16bit，符合预期。
 */
public class AudioChannel {

    private static final String TAG = "lx04.audio";

    private final int port;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object lock = new Object();

    private ServerSocket server;
    private Socket client;
    private OutputStream out;

    public AudioChannel(int port) {
        this.port = port;
    }

    public void start() {
        running.set(true);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "audio-accept");
        t.setDaemon(true);
        t.start();
    }

    private void acceptLoop() {
        try {
            // backlog 显式给大一点：重连频繁时不至于丢 SYN
            server = new ServerSocket(port, 16);
            Log.i(TAG, "listening on " + port);
            while (running.get()) {
                final Socket s = server.accept();
                synchronized (lock) {
                    if (client != null) {
                        try {
                            client.close();
                        } catch (IOException ignored) {
                        }
                    }
                    client = s;
                    try {
                        out = new BufferedOutputStream(s.getOutputStream(), 32 * 1024);
                    } catch (IOException e) {
                        out = null;
                    }
                }
                Log.i(TAG, "mac connected");

                // 每个连接单独开监控线程。以前是在 accept 线程里直接 read，
                // 一旦对端半死（拔线/WiFi 掉）就永远卡住，新连接只能排队；
                // 排满 backlog 后内核直接丢 SYN，Mac 侧 connect 超时。
                Thread mon = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            InputStream in = s.getInputStream();
                            while (in.read() != -1) {
                                // 只读不写：唯一目的是感知对端关闭
                            }
                        } catch (IOException ignored) {
                        } finally {
                            boolean current;
                            synchronized (lock) {
                                current = (client == s);
                                if (current) {
                                    client = null;
                                    out = null;
                                }
                            }
                            try {
                                s.close();
                            } catch (IOException ignored) {
                            }
                            if (current) Log.i(TAG, "mac disconnected");
                        }
                    }
                }, "audio-mon");
                mon.setDaemon(true);
                mon.start();
            }
        } catch (IOException e) {
            if (running.get()) Log.e(TAG, "accept failed", e);
        }
    }

    public boolean isConnected() {
        synchronized (lock) {
            return out != null;
        }
    }

    /** 线程安全。没连接时静默丢弃，不抛异常，避免录音线程被打断。 */
    public void write(byte[] buf, int len) {
        synchronized (lock) {
            if (out == null) return;
            try {
                out.write(buf, 0, len);
                out.flush();
            } catch (IOException e) {
                Log.w(TAG, "write failed, drop client");
                out = null;
            }
        }
    }
}
