"""frames.py ЗАПИСЬ.mp4 КАРТИНКА.png [шаг с] [столбцов] [верх] [низ]: кадры записи экрана одной картинкой. Верх и низ в долях высоты."""
import sys

import av
from PIL import Image, ImageDraw

src, out = sys.argv[1:3]
step, cols, top, bottom = (float(sys.argv[i]) if len(sys.argv) > i else d for i, d in ((3, .4), (4, 6), (5, 0), (6, 1)))
shots, last = [], -9.0
with av.open(src) as box:
    for f in box.decode(video=0):
        t = float(f.pts * f.time_base)
        if t - last < step - .001:
            continue
        last = t
        im = f.to_image()
        im = im.crop((0, int(im.height * top), im.width, int(im.height * bottom)))
        im = im.resize((270, im.height * 270 // im.width))
        ImageDraw.Draw(im).text((4, 4), f'{t:.1f}', fill=(255, 60, 60))
        shots.append(im)
cols = int(cols)
rows = -(-len(shots) // cols)
page = Image.new('RGB', (270 * cols, shots[0].height * rows))
for i, im in enumerate(shots):
    page.paste(im, (270 * (i % cols), im.height * (i // cols)))
page.save(out)
print(len(shots), page.size)
