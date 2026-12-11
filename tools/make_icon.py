"""生成 A2DP Soft Fix 的桌面图标：淡绿纯色圆角底 + 白色蓝牙符号。"""
from PIL import Image, ImageDraw
import os

BASE = 512
SIZES = {"mipmap-mdpi": 48, "mipmap-hdpi": 72, "mipmap-xhdpi": 96,
         "mipmap-xxhdpi": 144, "mipmap-xxxhdpi": 192}

LIGHT_GREEN = (112, 194, 151)   # #70C297（比 #7DD8A8 深 10%）
WHITE = (255, 255, 255, 255)


def rounded_mask(size, radius):
    m = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(m)
    d.rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
    return m


def make_icon(size):
    scale = size / BASE

    # 背景：纯色圆角矩形
    bg = Image.new("RGBA", (size, size), LIGHT_GREEN + (255,))
    bg.putalpha(rounded_mask(size, int(120 * scale)))

    # 白色蓝牙符号
    fg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(fg)
    w = int(44 * scale)
    r = w // 2

    def seg(p1, p2):
        x1, y1 = p1[0] * scale, p1[1] * scale
        x2, y2 = p2[0] * scale, p2[1] * scale
        d.line([(x1, y1), (x2, y2)], fill=WHITE, width=w)
        for (x, y) in ((x1, y1), (x2, y2)):
            d.ellipse([x - r, y - r, x + r, y + r], fill=WHITE)

    # 竖线
    seg((256, 96), (256, 416))
    # 右上折线
    seg((256, 96), (352, 176))
    seg((352, 176), (160, 336))
    # 左下折线
    seg((256, 416), (352, 336))
    seg((352, 336), (160, 176))

    out = Image.alpha_composite(bg, fg)
    return out


def main():
    res = os.path.join(os.path.dirname(os.path.abspath(__file__)), "lsposed_a2dp", "res")
    for folder, px in SIZES.items():
        d = os.path.join(res, folder)
        os.makedirs(d, exist_ok=True)
        icon = make_icon(px * 4).resize((px, px), Image.LANCZOS)  # 先生成高分辨率再缩，线条更顺
        path = os.path.join(d, "ic_launcher.png")
        icon.save(path)
        print("wrote", path, icon.size)

    preview = make_icon(BASE)
    preview.save(os.path.join(os.path.dirname(os.path.abspath(__file__)), "_shots", "icon_preview.png"))
    print("preview written")


if __name__ == "__main__":
    main()
