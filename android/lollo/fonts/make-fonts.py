#!/usr/bin/env python3
"""Cut the app's static font files from the Schibsted Grotesk variable font.

    android/lollo/fonts/make-fonts.py    # rewrites src/androidMain/res/font/*.ttf

Source: google/fonts at SOURCE_COMMIT, checked against SOURCE_SHA256. The license
is OFL.txt beside this script; each file also names it in its name table.

Android reads variable fonts from API 26 and the app's minSdk is 24, so each
weight that Theme.kt's Type uses is a file of its own. Two changes to the source:
  - Tabular figures ("tnum") cover the digits only. The source also gives ".",
    ":" and "," a full digit's width, which sets "5.5 km" as "5 . 5 km".
  - Layout features the app never turns on are left out, with their glyphs.

Needs fontTools. The output files are committed, so a build doesn't need it.
"""
import hashlib
import os
import urllib.request
from io import BytesIO
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

SOURCE_COMMIT = "df02f2927dd762dff37ea2228ef0fa9d32768c8d"
SOURCE_URL = (
    f"https://raw.githubusercontent.com/google/fonts/{SOURCE_COMMIT}"
    "/ofl/schibstedgrotesk/SchibstedGrotesk%5Bwght%5D.ttf"
)
SOURCE_SHA256 = "6ceeadf6be8e1fd7687011c7fa38ed0edd1abe967a0b73d97caec183552e823d"
OUT = Path(__file__).resolve().parent.parent / "src/androidMain/res/font"
WEIGHTS = {"regular": 400, "medium": 500, "bold": 700, "extrabold": 800}
FEATURES = ["calt", "case", "ccmp", "kern", "liga", "locl", "mark", "mkmk", "tnum"]
DIGITS = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"}


def tabular_digits_only(font):
    gsub = font["GSUB"].table
    for record in gsub.FeatureList.FeatureRecord:
        if record.FeatureTag != "tnum":
            continue
        for index in record.Feature.LookupListIndex:
            for sub in gsub.LookupList.Lookup[index].SubTable:
                sub = getattr(sub, "ExtSubTable", sub)
                sub.mapping = {k: v for k, v in sub.mapping.items() if k in DIGITS}


def main():
    source = urllib.request.urlopen(SOURCE_URL).read()
    if hashlib.sha256(source).hexdigest() != SOURCE_SHA256:
        raise SystemExit("the font source does not match SOURCE_SHA256")
    OUT.mkdir(parents=True, exist_ok=True)
    for name, weight in WEIGHTS.items():
        # The source's own time stamp, so the same source gives the same bytes.
        font = TTFont(BytesIO(source), recalcTimestamp=False)
        font = instantiateVariableFont(font, {"wght": weight}, updateFontNames=True)
        tabular_digits_only(font)
        options = subset.Options()
        options.layout_features = FEATURES
        options.name_IDs = ["*"]
        options.notdef_outline = True
        options.recalc_timestamp = False
        cut = subset.Subsetter(options)
        cut.populate(unicodes=font.getBestCmap().keys())
        cut.subset(font)
        path = OUT / f"schibsted_grotesk_{name}.ttf"
        font.save(path)
        print(path.name, os.path.getsize(path))


if __name__ == "__main__":
    main()
