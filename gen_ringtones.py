# 生成 4 段内置铃声 wav（纯标准库，无第三方依赖）
# 输出到 res/raw/：gentle(轻柔琶音) alarm(硬核警报) beep(急促哔哔) chime(风铃)
import wave, math, struct, random, os

SR = 44100
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "res", "raw")
os.makedirs(OUT, exist_ok=True)

def write_wav(name, samples):
    path = os.path.join(OUT, name + ".wav")
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        frames = bytearray()
        for s in samples:
            v = max(-1.0, min(1.0, s))
            frames += struct.pack("<h", int(v * 32767))
        w.writeframes(bytes(frames))
    print(name + ".wav", len(samples) / SR, "s")

def env_decay(t, dur, k=4.0):
    return math.exp(-k * t / dur)

def tone(freq, dur, vol=0.6, k=4.0, harm=(1.0, 0.35)):
    n = int(SR * dur)
    out = []
    for i in range(n):
        t = i / SR
        v = 0.0
        for m, a in harm.items() if isinstance(harm, dict) else enumerate(harm):
            pass
        # 基频 + 二次谐波
        v = harm[0] * math.sin(2 * math.pi * freq * t) \
          + harm[1] * math.sin(2 * math.pi * freq * 2 * t)
        out.append(v * vol * env_decay(t, dur, k))
    return out

# 1) 轻柔琶音：C大调上行琶音循环 ~12s
notes = [261.63, 329.63, 392.0, 523.25, 659.25, 523.25, 392.0, 329.63]
gentle = []
for f in notes:
    gentle += tone(f, 1.5, vol=0.5, k=2.2, harm=(1.0, 0.2))
write_wav("gentle", gentle)

# 2) 硬核警报：600<->900Hz 扫频 ~6s，电子警报感
alarm = []
n = int(SR * 6)
for i in range(n):
    t = i / SR
    ph = 2.5  # 扫频调制 Hz
    f = 750 + 150 * math.sin(2 * math.pi * ph * t)
    sq = math.sin(2 * math.pi * f * t)
    sq = math.copysign(1.0, sq) * abs(sq)  # 轻微方波化
    alarm.append(sq * 0.75)
write_wav("alarm", alarm)

# 3) 急促哔哔：880Hz 双连组 ~8s
beep = []
while len(beep) < SR * 8:
    beep += tone(880, 0.18, vol=0.85, k=0.8, harm=(1.0, 0.1))
    beep += [0.0] * int(SR * 0.12)
    beep += tone(880, 0.18, vol=0.85, k=0.8, harm=(1.0, 0.1))
    beep += [0.0] * int(SR * 0.45)
write_wav("beep", beep)

# 4) 风铃：五声音阶高频簇随机散布 ~10s
random.seed(20261228)
pent = [1046.5, 1174.7, 1318.5, 1568.0, 1760.0, 2093.0]
total = int(SR * 10)
chime = [0.0] * total
for _ in range(60):
    start = random.randint(0, total - SR)
    f = random.choice(pent)
    dur = random.uniform(1.2, 2.4)
    vol = random.uniform(0.15, 0.4)
    n = int(SR * dur)
    for i in range(n):
        t = i / SR
        v = math.sin(2 * math.pi * f * t) + 0.3 * math.sin(2 * math.pi * f * 2.76 * t)
        j = start + i
        if j < total:
            chime[j] += v * vol * env_decay(t, dur, k=3.0)
write_wav("chime", chime)
print("done")
