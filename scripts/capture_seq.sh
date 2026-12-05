#!/system/bin/sh
# 顺序录三个候选采集设备，避免并发把音频子系统搞挂
for d in 1 6 8; do
    rm -f /data/local/tmp/z$d.wav
    tinycap /data/local/tmp/z$d.wav -D 0 -d $d -c 1 -r 16000 -b 16 -T 8 >/dev/null 2>&1
done
echo DONE
