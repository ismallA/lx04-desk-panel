#!/system/bin/sh
# 同时录 5 个 ALSA 采集设备，用于定位真正的麦克风
for d in 1 3 5 6 8; do rm -f /data/local/tmp/z$d.wav; done
for d in 1 3 5 6 8; do
    tinycap /data/local/tmp/z$d.wav -D 0 -d $d -c 1 -r 16000 -b 16 -T 18 >/dev/null 2>&1 &
done
wait
echo DONE
