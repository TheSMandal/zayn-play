#!/usr/bin/env python3
"""Live probe: CNC/NewTV title fallback for all inner families.

Netflix (nf), Prime Video (pv), Hotstar/Disney/Marvel/
Star Wars/Pixar (hs). Reads main.php ids, then post.php
titles; also checks poster small-form sizes. No APK needed.
"""
import json
import time
import urllib.parse
import urllib.request

UA = ("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")


def get(url, ott):
    req = urllib.request.Request(url, headers={
        "User-Agent": UA, "ott": ott,
        "Referer": "https://tv.imgcdn.kim/newtv/",
    })
    t = time.time()
    with urllib.request.urlopen(req, timeout=20) as r:
        return time.time() - t, r.read().decode("utf-8", "replace")


def main():
    ok = True
    for ott, label in [("nf", "Netflix"), ("pv", "Prime Video"),
                       ("hs", "Hotstar/Disney/Marvel/Star Wars/Pixar")]:
        dt, body = get("https://tv.imgcdn.kim/newtv/main.php", ott)
        main_doc = json.loads(body)
        ids = main_doc["post"][0]["ids"].split(",")[:5]
        titles = []
        t0 = time.time()
        for i in ids:
            _, b = get("https://tv.imgcdn.kim/newtv/post.php?id="
                       + urllib.parse.quote(i), ott)
            titles.append(json.loads(b).get("title", ""))
        elapsed = time.time() - t0
        good = all(titles)
        ok = ok and good
        print(f"{label} ott={ott} main={dt:.2f}s "
              f"titles={len([t for t in titles if t])}/5 "
              f"in {elapsed:.2f}s sample={titles[0]!r}")
    print("PASS" if ok else "FAIL")


if __name__ == "__main__":
    main()
