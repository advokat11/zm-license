
from PIL import Image, ImageDraw
import os
base = r"C:\Users\user\Documents\deepseek-harness\default-workspace\zm-lsposed\app\src\main\res"
for dpi, size in [("mipmap-hdpi",72),("mipmap-xhdpi",96),("mipmap-xxhdpi",144)]:
    img = Image.new("RGBA",(size,size),(0,0,0,0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0,0,size-1,size-1], radius=size//5, fill=(15,110,86,255))
    w = max(2,size//14)
    d.text((size*0.30, size*0.22), "Z", fill=(255,255,255,255))
    p = os.path.join(base, dpi, "ic_launcher.png")
    img.save(p)
    print(p, os.path.getsize(p))
