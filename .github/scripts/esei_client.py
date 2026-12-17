"""Load only public client constants for PR 88. Never execute upstream code."""
import hashlib
import os
import re
import sys
import urllib.request
import zipfile

SOURCE = ("https://raw.githubusercontent.com/banishwor/esei/"
          "e957dc9da4fded0d7047c36a4352199a91b0d273/"
          "app/src/main/java/com/music/bitchord/data/innertube/potoken/PoTokenWebView.kt")
DIGEST = "efa6dee2dffd0ca0ba2552886cc0e0d04f3be79eff96c358c1fb3b8dbb9a07f6"
NAMES = ("GOOGLE_API_KEY", "REQUEST_KEY")


def configure(source):
    if hashlib.sha256(source).hexdigest() != DIGEST:
        raise ValueError("Unexpected Esei source revision")
    values = {}
    for name in NAMES:
        value, = re.findall(r'private const val ' + name + r' = "([a-zA-Z0-9_-]+)"', source.decode())
        values["ORG_GRADLE_PROJECT_ESEI_" + name] = value
    with open(os.environ["GITHUB_ENV"], "a") as env:
        for key, value in values.items():
            print(f"{key}={value}", file=env)


def verify(apk):
    missing = {os.environ["ORG_GRADLE_PROJECT_ESEI_" + name].encode() for name in NAMES}
    with zipfile.ZipFile(apk) as archive:
        for entry in archive.namelist():
            if re.fullmatch(r"classes[0-9]*\.dex", entry):
                data = archive.read(entry)
                missing = {v for v in missing if not v or v not in data}
    if missing:
        raise ValueError("Esei client configuration missing from APK")
    print("Both Esei public client parameters present in APK")


if __name__ == "__main__":
    if len(sys.argv) > 1:
        verify(sys.argv[1])
    else:
        with urllib.request.urlopen(SOURCE, timeout=30) as response:
            configure(response.read(100000))
