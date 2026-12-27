# Turn a generated artwork into the adaptive-icon foreground:
# key out a flat background -> crop subject -> 432x432 canvas (108dp @xxxhdpi)
# Usage: python make_icon.py [source.png]  (default: ComfyUI output earalarm_icon_00001_.png)
import sys, os
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "icon_source.png")
OUT_FORE = os.path.join(HERE, "res", "mipmap-xxxhdpi", "ic_launcher_fore.png")

img = Image.open(SRC).convert("RGBA")
w, h = img.size
px = img.load()

# 1) 背景色 = 四角 24x24 平均
def avg_corner(x0, y0):
    r = g = b = n = 0
    for x in range(x0, x0 + 24):
        for y in range(y0, y0 + 24):
            p = px[x, y]
            r += p[0]; g += p[1]; b += p[2]; n += 1
    return (r / n, g / n, b / n)

corners = [avg_corner(0, 0), avg_corner(w - 24, 0), avg_corner(0, h - 24), avg_corner(w - 24, h - 24)]
bg = tuple(sum(c[i] for c in corners) / 4 for i in range(3))
print("背景色: #%02X%02X%02X" % (round(bg[0]), round(bg[1]), round(bg[2])))

# 2) 色距抠透明：<40 全透，40~120 线性过渡，>120 保留
CUT_IN, CUT_OUT = 40, 120
minx, miny, maxx, maxy = w, h, 0, 0
for y in range(h):
    for x in range(w):
        p = px[x, y]
        d = ((p[0] - bg[0]) ** 2 + (p[1] - bg[1]) ** 2 + (p[2] - bg[2]) ** 2) ** 0.5
        if d < CUT_IN:
            px[x, y] = (p[0], p[1], p[2], 0)
        elif d < CUT_OUT:
            a = int((d - CUT_IN) / (CUT_OUT - CUT_IN) * 255)
            px[x, y] = (p[0], p[1], p[2], a)
        else:
            if x < minx: minx = x
            if x > maxx: maxx = x
            if y < miny: miny = y
            if y > maxy: maxy = y

# 3) 裁主体（留 8px 余量）
minx = max(0, minx - 8); miny = max(0, miny - 8)
maxx = min(w - 1, maxx + 8); maxy = min(h - 1, maxy + 8)
body = img.crop((minx, miny, maxx + 1, maxy + 1))
print("主体尺寸:", body.size)

# 4) adaptive icon 前景：432x432 画布（108dp@xxxhdpi），内容缩到高 ~250px 居中（安全区 66/108 内）
canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
scale = 250 / body.height
nw = max(1, int(body.width * scale))
small = body.resize((nw, 250), Image.LANCZOS)
canvas.paste(small, ((432 - nw) // 2, (432 - 250) // 2))
import os
os.makedirs(os.path.dirname(OUT_FORE), exist_ok=True)
canvas.save(OUT_FORE)
print("前景已存:", OUT_FORE)
