"""Copies the Android app's icons: vector drawables to the SVGs in vibeplayer/icons. Run after changing an icon."""
import os
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
SOURCE = os.path.join(HERE, "../../app/src/main/res/drawable")
TARGET = os.path.join(HERE, "../vibeplayer/icons/hicolor/scalable/actions")
A = "{http://schemas.android.com/apk/res/android}"
SKIP = ("ic_launcher", "ic_shortcut")


def convert(xml):
    root = ET.fromstring(xml)
    paths = "".join(f'<path d="{p.get(A + "pathData")}"' + (' fill-rule="evenodd"' if p.get(A + "fillType") == "evenOdd" else "") + "/>"
                    for p in root.iter("path"))
    w, h = root.get(A + "viewportWidth"), root.get(A + "viewportHeight")
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 {float(w):g} {float(h):g}">{paths}</svg>\n'


def icons():
    """{file name: svg text}"""
    out = {}
    for name in sorted(os.listdir(SOURCE)):
        if name.startswith("ic_") and not name.startswith(SKIP):
            with open(os.path.join(SOURCE, name), encoding="utf-8") as f:
                out[f"vp-{name[3:-4].replace('_', '-')}-symbolic.svg"] = convert(f.read())
    return out


if __name__ == "__main__":
    os.makedirs(TARGET, exist_ok=True)
    wanted = icons()
    for old in set(os.listdir(TARGET)) - set(wanted):
        os.remove(os.path.join(TARGET, old))
    for name, text in wanted.items():
        with open(os.path.join(TARGET, name), "w", encoding="utf-8") as f:
            f.write(text)
    sys.stdout.write(f"{len(wanted)} icons\n")
