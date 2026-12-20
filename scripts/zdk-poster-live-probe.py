#!/usr/bin/env python3
"""Live probe: ZDK Serials missing posters (screenshot 1000206826).

Proves posterUrl presence/host/headers from live data: the plugin
(v3 dex) takes a.zdk-card img[src] raw with title .zdk-ttl, so this
fetches the same section pages the plugin fetches, prints the card
poster URLs, then fetches posters browser-UA vs bare to show the
Cloudflare header gate. No APK needed."""
import re
import urllib.error
import urllib.request

UA = ("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
BASE = "https://zdkserials.site"


def get(url, headers):
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


def main():
    ok = True
    for lang in ["tamil", "telugu", "bengali"]:
        code, _, body = get(f"{BASE}/{lang}/latest-episodes/",
                            {"User-Agent": UA})
        html = body.decode("utf-8", "replace")
        cards = re.findall(
            r'<a[^>]*class="[^"]*zdk-card[^"]*"[^>]*>(.*?)</a>', html, re.S)
        print(f"== {lang}: HTTP {code} cards={len(cards)}")
        for card in cards[:3]:
            ttl = re.search(r'zdk-ttl[^>]*>([^<]*)<', card)
            img = re.search(r'<img[^>]*\ssrc="([^"]*)"', card)
            title = ttl.group(1).strip() if ttl else "?"
            poster = img.group(1) if img else ""
            print(f"  {title}: {poster}")
            if not poster.startswith("https://"):
                ok = False
                continue
            c1, h1, b1 = get(poster, {
                "User-Agent": UA,
                "Accept": "image/webp,image/jpeg,image/png,image/gif",
                "Referer": BASE,
            })
            c2, _, _ = get(poster, {})
            print(f"    browser-identity: {c1} {h1.get('Content-Type')} "
                  f"{len(b1)}B | bare: {c2}")
            if c1 != 200:
                ok = False
    print("PROBE", "OK" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
