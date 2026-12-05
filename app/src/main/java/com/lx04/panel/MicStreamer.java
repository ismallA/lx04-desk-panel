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
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            Log.e(TAG, "getMinBufferSize returned " + minBuf);
            return false;
        }
        // 200ms 缓冲，太小容易 underrun，太大会顶高延迟
        int bufSize = Math.max(minBuf, SAMPLE_RATE * 2 / 5);

        try {
            record = new AudioRecord(chooseSource(),
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO,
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

    /**
     * 音源可选：读 /data/local/tmp/lx04.src（一行整数），没有就用 MIC。
     * 官方常量的值：DEFAULT=0 MIC=1 VOICE_UPLINK=2 VOICE_DOWNLINK=3 VOICE_CALL=4
     * CAMCORDER=5 VOICE_RECOGNITION=6 VOICE_COMMUNICATION=7 REMOTE_SUBMIX=8 UNPROCESSED=9
     *
     * 为什么需要这个：LX04 的厂商 HAL 对不同音源走不同的采集通路，
     * 有的通路上被 VPM 加了降噪/滤波，语音频段会被削平。换音源是唯一能绕过它的开关。
     */
    private int chooseSource() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.FileReader("/data/local/tmp/lx04.src"));
            String line = r.readLine();
            r.close();
            if (line != null) {
                int v = Integer.parseInt(line.trim());
                Log.i(TAG, "使用自定义音源 " + v);
                return v;
            }
        } catch (Exception ignored) {
            // 文件不存在或格式不对：用默认
        }
        return MediaRecorder.AudioSource.MIC;
    }

    private void loop() {
        // 按 HAL 周期读：MTK 48k 下 HAL 每 20ms 产出 960 帧 = 1920 字节。
        // 用 2048 字节读会和 1920 的周期错位，每次读都会跨帧重叠 → 大量重复帧。
        byte[] buf = new byte[3840];
        final long bytesPerSec = (long) SAMPLE_RATE * 4; // s16le 单声道
        final long t0 = System.nanoTime();
        long sent = 0;
        while (active) {
            // 按实时速率节流：先等到"下一个缓冲应该产生"的时刻再读。
            // 不节流的话 MTK HAL 在缓冲未更新时会立刻返回旧数据，
            // 读得比麦克风生产快 → 同一帧被重复发送，速率虚高数倍、播放变调。
            long expectedNs = (sent + buf.length) * 1_000_000_000L / bytesPerSec;
            long elapsed = System.nanoTime() - t0;
            if (elapsed < expectedNs) {
                long sleepMs = (expectedNs - elapsed) / 1_000_000L;
                if (sleepMs > 0) {
                    try {
                        Thread.sleep(sleepMs);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
            int n = record.read(buf, 0, buf.length);
            if (n > 0) {
                channel.write(buf, n);
                sent += n;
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
        Log.i(TAG, "stopped, sent " + sent + " bytes");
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
