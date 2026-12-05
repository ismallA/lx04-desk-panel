package com.lx04.panel;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

/**
 * 麦克风采集 → PCM → TCP。
 *
 * Android 8.1 的并发采集策略比 Android 10 宽松（10 才引入"同时只允许一个 App 采集"），
 * 所以小爱在跑的时候这里通常也能拿到数据。真拿不到就退到"按住说话"模式，
 * 并在 UI 上明确显示失败原因，不要静默装成功。
 */
public class MicStreamer {

    private static final String TAG = "lx04.mic";

    public static final int SAMPLE_RATE = 48000;

    private final AudioChannel channel;

    private AudioRecord record;
    private Thread worker;
    private volatile boolean active = false;

    public MicStreamer(AudioChannel channel) {
        this.channel = channel;
    }

    public boolean isActive() {
        return active;
    }

    /**
     * @return true 表示开始推流；false 表示初始化失败（无权限 / 被占用 / 硬件异常）
     */
    public synchronized boolean start() {
        if (active) return true;

        int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            Log.e(TAG, "getMinBufferSize returned " + minBuf);
            return false;
        }
        // 200ms 缓冲，太小容易 underrun，太大会顶高延迟
        int bufSize = Math.max(minBuf, SAMPLE_RATE * 2 / 5);

        try {
            record = new AudioRecord(MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
        } catch (Exception e) {
            Log.e(TAG, "AudioRecord ctor failed", e);
            record = null;
            return false;
        }

        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord not initialized (mic busy or permission denied)");
            record.release();
            record = null;
            return false;
        }

        active = true;
        record.startRecording();

        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "mic-stream");
        worker.setPriority(Thread.MAX_PRIORITY);
        worker.start();
        Log.i(TAG, "streaming 48k mono s16le");
        return true;
    }

    private void loop() {
        byte[] buf = new byte[2048]; // 1024 帧 ≈ 21ms
        while (active) {
            int n = record.read(buf, 0, buf.length);
            if (n > 0) {
                channel.write(buf, n);
            } else if (n < 0) {
                Log.e(TAG, "read error " + n);
                break;
            }
        }
        try {
            record.stop();
        } catch (IllegalStateException ignored) {
        }
        record.release();
        record = null;
        Log.i(TAG, "stopped");
    }

    public synchronized void stop() {
        if (!active) return;
        active = false;
        if (worker != null) {
            try {
                worker.join(600);
            } catch (InterruptedException ignored) {
            }
            worker = null;
        }
    }
}
