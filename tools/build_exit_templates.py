"""Rebuild the optional offline 20x10 caption templates from two local font files."""
from argparse import ArgumentParser
import hashlib
import json
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont


def caption(word, font):
    image = Image.new("L", (200, 95), 0)
    ImageDraw.Draw(image).text((0, 0), word, font=font, fill=255, anchor="lt")
    cropped = np.asarray(image.crop(image.getbbox()))
    return cv2.resize(cropped, (20, 10), interpolation=cv2.INTER_AREA).tobytes().hex()


def main():
    args = ArgumentParser(description=__doc__)
    args.add_argument("regular", type=Path)
    args.add_argument("bold", type=Path)
    args.add_argument("output", type=Path)
    options = args.parse_args()
    fonts = [ImageFont.truetype(str(path), 62) for path in (options.regular, options.bold)]
    rows = [{"word": word, "gray": caption(word, font)}
            for word in ("跳过", "关闭", "跳過", "Skip") for font in fonts]
    data = dict(schema=1, width=20, height=10, templates=rows)
    raw = (json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n").encode()
    options.output.write_bytes(raw)
    print(hashlib.sha256(raw).hexdigest(), options.output)


if __name__ == "__main__":
    main()
