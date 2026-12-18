<p align="center">
  <img src="docs/logo.png" alt="Zayn Play logo" width="128" />
</p>

<h1 align="center">Zayn Play</h1>

<p align="center"><b>WATCH ANYWHERE. ANYTIME.</b></p>

<p align="center">
  <a href="https://github.com/TheSMandal/zayn-play/actions/workflows/build-apk.yml"><img src="https://github.com/TheSMandal/zayn-play/actions/workflows/build-apk.yml/badge.svg" alt="Build status" /></a>
  <img src="https://img.shields.io/badge/version-2.3.3-00C2A8.svg" alt="Version 2.3.3" />
  <a href="https://www.gnu.org/licenses/gpl-3.0"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="License: GPL v3" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-green.svg" alt="Android 8.0+" />
</p>

<p align="center">
  Zayn Play is Samim Mandal's own streaming app — movies, series, anime and live TV, in one place.<br />
  Watch from providers you install, switch between them from the tabs on top, and search everything at once.
</p>

<p align="center">
  <a href="https://zaynplay.netlify.app">Website</a> •
  <a href="https://github.com/TheSMandal/zayn-play/releases">Download</a> •
  <a href="https://github.com/TheSMandal/zayn-play/issues">Report an issue</a>
</p>

---

## Download Zayn Play APK

Download the latest **Zayn Play APK** for Android from [GitHub Releases](https://github.com/TheSMandal/zayn-play/releases/latest) or the [official website](https://zaynplay.netlify.app). Zayn Play is an Android streaming app and video player for movies, web series, anime and live TV — watch anywhere, anytime.

**Keywords:** Zayn Play, ZaynPlay, Zayn Play APK download, Android streaming app, movies app, web series app, anime app, live TV app, video player, ExoPlayer, Media3, Kotlin, Jetpack Compose.

## What's new in v2.3.3

- The ZAYN PLAY wordmark is a little bigger on Home and in the player watermark, so it reads clearly in both places. It is only slightly larger, and because it is drawn as real text from the bundled font there is no quality loss.

## What's new in v2.3.2

- Adding a repository is instant now: the new repo card appears the moment it is added and only that repo's providers load in the background — the whole catalog no longer goes to a loading screen and re-fetches every repo before the new one shows. Adding by shortcode is also capped so a slow shortcode service cannot hold the add spinning.
- MovieBoxIN (from the CNC repo) is the MovieBox in Samim's repo now, replacing the previous MovieBox; its icon shows instantly like the other picked providers.

## What's new in v2.3.1

- Buffering fixed at the root: a cache-bypass header meant only for the stream playlist was being sent on every video segment request, forcing each segment past the CDN edge cache to the origin — on a fast connection that per-segment delay was the buffering. Segments now fetch normally, exactly like CloudStream, while playlists still always load fresh so a stored error page can never replay.
- Playback now resumes after a stall with the same buffer cushion CloudStream uses (5 seconds instead of 1.5), so one network dip no longer turns into repeated buffering. The opening screen still completes server + buffer loading before the player opens directly playing.

## What's new in v2.3.0

- CNC Verse providers (Netflix, Prime Video, Hotstar, Disney) fixed at the root, CloudStream-style: one server search per play — the Details warm-up now hands its links straight to Play instead of searching again and throwing the first result away, and the search is never cut short while only one server is in hand.
- Playback no longer shares the app's web cache or Secure DNS for these providers: a stored error page can no longer be replayed instead of the video, and the stream resolves exactly like CloudStream does. Stream children are fetched untouched, stale cookies from a failed attempt are never replayed, and recovery can retry the same server with its fresh link instead of giving up.

## What's new in v2.2.9

- Details first, then server: the Details page now loads fully and appears together before any server search starts — the CNC Verse warm-up only begins after the page is on screen, so it can never slow the page down. Episode thumbnails also load on the priority lane.
- Hotstar playback error fixed at the root: a signed stream manifest can no longer be served from cache (a stored error page was being replayed on every Retry), and if a server returns a non-playlist page, the player now tries validated alternatives — cache-bypass, WebView clearance cookies, and no child-token re-attach — instead of repeating the identical failing request.
- Home: the gap between ZAYN PLAY and the green dot + provider name is much smaller.

## What's new in v2.2.8

- CNC Verse first play is fast again: the cold server search that used to run after tapping Play now runs quietly while you read the Details page (CNC Verse inner providers only, once per app open, nothing downloaded or shown). Every other provider is unchanged.
- Sync: a deleted repository now stays deleted — deletions are remembered and can no longer be brought back by an older cloud copy, and a pending sync is remembered across app restarts instead of being lost.
- Clean-up: duplicate logo copies removed from the app package.

## What's new in v2.2.7

- Details page now loads together: a brief loading screen, then the photo, title, episodes and everything else appear at once instead of piece by piece. Series open on the first season straight away, with no reshuffle.
- CNC Verse providers (Netflix, Prime Video, Hotstar, Disney) play more reliably: one uninterrupted server search like CloudStream, no extra pre-checks burning the stream link, and recovery that tries the next server instead of restarting the whole search again and again.
- Picking a server from the server list now plays from that exact list instead of searching again, and the player loading screen lifts as soon as the video actually starts instead of hiding a playing stream.

## What's new in v2.2.6

- The ZAYN PLAY wordmark now uses the picked Baloo 2 ExtraBold font (wordmark font preview design 3), bundled in the app so it paints instantly — ZAYN in white, PLAY in the logo's teal-to-blue gradient, on Home and in the player watermark.
- Under the wordmark the dot is now green (active) and the name beside it is the selected provider's name, not the profile name.
- Details hero is faster: when the wide backdrop is already known (from the feed or an earlier visit to that title) it starts loading the moment you tap, in parallel with the details fetch, and paints with no fade once it lands. Still one image only — never the poster first and then a different image.

## What's new in v2.2.5

- New logo everywhere (logo preview design 28, "White Teal TV"): a white tile with a teal-to-blue gradient TV and play mark — now the launcher icon, the OTP email, the website and this README. Inside the app (Home corner, splash, login, sign-up, OTP, profiles and the update screen) the same mark sits on a transparent background so it matches the Dark and Light theme colours, and the PLAY wordmark uses the same teal-to-blue gradient. The navbar is unchanged.

## What's new in v2.2.4

- Navbar is softer and easier to read in Dark and Light: near-solid soft bar instead of strong glass, clearer labels and icons, same Design 8 shape and sliding pill.
- "Play in external player" now works from every long-press menu (Home, Search, Library, lists, Continue Watching and Details), shows that it is opening right away, and reports the real reason if it cannot open instead of silently opening the internal player.
- Home content no longer scrolls over the status bar icons; a clean theme strip keeps the clock and battery area clear.
- Under the ZAYN PLAY wordmark there is now a small glowing red dot with your profile name, instead of the provider icon and name.

## What's new in v2.2.3

- Details page hero now shows one image only: the wide backdrop from the start, never the poster first and then a different image. The poster is used only when a title has no backdrop.
- Known provider icons are bundled in the app and paint instantly with no internet wait; unknown providers still load their icon online. Providers themselves are still never bundled — they appear only when you add a repo.
- Faster loading: hero images load on the priority lane, a larger cached poster is reused for smaller cards instead of downloading again, and cast/episode photos decode at their display size while staying sharp.

## What's new in v2.2.2

- New theme: Dark is now true AMOLED black and Light is clean white, with the same interface everywhere.
- Navbar Design 8 "Outline Glass" on every screen: transparent glass bar with a clear outline, outline icons and the sliding pill.

## What's new in v2.2.1

- Full audit fixes: CNC Verse stream/probe requests no longer pass through the Cloudflare interceptor, plugin insecure client initialised like CloudStream, deleted repos cannot return from a background manifest fetch, every settings change syncs, posters retry less, and update checks fetch fewer releases.
- Server loading now finishes entirely on the opening screen: the player interface opens only when the video is directly playing (first frame rendered and playback running), so there is no second loading spinner on the player.

## What's new in v2.2.0

- Profile isolation fixed: provider add-ons, provider order and search no longer leak between profiles. Switching, boot auto-switch and restore now clear every profile-scoped cache, a repo added in one profile stays hidden in profiles created later, and search only uses providers ON in the active profile.
- CNC Verse providers (Netflix, Prime Video, Hotstar, Disney) find servers like they do in CloudStream: the plugin's own bypass now runs untouched instead of being intercepted, and its server search gets the full time it needs in one attempt.

## What's new in v2.1.99

- Profiles are back: switch, add and PIN-lock profiles from Settings, with Who's Watching on open — each profile keeps its own library, progress, providers and settings.
- The Network settings menu is removed with all its options; Secure DNS is back in General as the only DNS option, and the app is lighter without the proxy/AntiDPI engines.

## What's new in v2.1.98

- CNC Verse providers (Netflix, Prime Video, Hotstar, Disney) get the full time their server search needs in one attempt, so playback is no longer cut off while the server check is still running.

## What's new in v2.1.97

- The provider card on the Details page now shows only the provider icon and name — the provider URL under the name is removed for every provider.
- CNC Verse providers (Netflix, Prime Video, Hotstar, Disney) play again: the Cloudflare bypass once more runs for the mirror server's plain block response while a video is loading, while feed, details and poster loading keep the strict protection that keeps them fast.

## What's new in v2.1.96

- Details opens faster: the "More Like This" row is removed, so no similar-title loading competes with the page, and the known title, poster and Play button paint instantly with no grey hold.
- No more "Untitled" cards: a title that is still loading shows a clean skeleton bar, and a card without a poster shows its real title and provider on a labelled tile instead of a blank box.
- Blank titles and missing posters heal more reliably: every blank card in the feed is queued (not just the first ones), and the real poster is saved together with the title so it is instant on the next visit.
- The Home hero prefers titles that already have a real title and poster.

## What's new in v2.1.95

- Background content download is off: no next-provider, details, link, topic-search or poster/icon prefetch competes with what is on screen. Content, posters and links load on demand only, so the visible page gets the full network.

## What's new in v2.1.94

- Content and posters load correctly again: the Cloudflare bypass now runs only on a real Cloudflare challenge, never on ordinary 403 responses from image/content servers, so it can no longer block feed, details and poster loading. CNC Verse playback keeps the real bypass.

## What's new in v2.1.93

- CNC Verse providers (Netflix, Prime Video, Hotstar, Disney) play again: real Cloudflare bypass with cookie replay, and mirror link resolution gets the time its probe needs.
- Player controls no longer fail with a wrong-thread error.
- Background title loading stays parked while reading Details and during playback.

## What's new in v2.1.92

- Play no longer waits on background link prefetch: bounded wait, then a fresh foreground resolve; background prefetch is short and never retries a timed-out provider.
- Stopping playback cancels background link work so it cannot compete with the next title.
- Title enrichment parks for the whole playback, runs at lower concurrency, and queues visible titles first.
- Cold start loads plugins with bounded concurrency.

## What's new in v2.1.91

- Loading ring fixed: it no longer jumps straight to 90% and sits there. Every play restarts the count at 1% and it travels evenly to 100% as the video loads.

## What's new in v2.1.90

- Smart background loading: only the hero titles, the next provider tab and near poster rails preload, one at a time, and any tap or Play cancels background work instantly so the foreground always wins.
- Much smaller cache: player disk buffer capped at 64 MB, posters 40 MB, network cache 20 MB — an oversized old cache is trimmed automatically on first use.

## What's new in v2.1.89

- Faster play start: direct-file mirror collection ends sooner once mirrors stop arriving, probe waits shortened, recovery re-resolve bounded, playback starts with less buffered media, and Details reveals known content sooner. Fixes loading sitting at 90% on many providers.

## What's new in v2.1.88

- The extra libmpv engine from the previous build is removed again, so the app is back to its smaller size. Videos that played but never advanced, and seeks that did nothing, are fixed in the main player instead: AC-3/E-AC-3/DTS/TrueHD/FLAC/ALAC audio now always decodes in software (hardware passthrough could freeze the position), tunneling and audio offload are off, an H.264 rendition is preferred when a stream offers both H.264 and HEVC, Matroska/fragmented-MP4/TS seeking indexes are handled explicitly, and a seek that lands frozen re-prepares the same link at the target once before moving to another server.

## What's new in v2.1.87

- Dead mirror servers are abandoned much faster: a stalled server is detected in seconds instead of up to half a minute, a failed server moves straight to the next mirror (including on 401/403) instead of retrying the same dead link, and the whole recovery is bounded so it cannot sit buffering for minutes.
- Server probing is honest now: a mirror is only called working when its real video bytes are seen (an HTML error page with a 200 status no longer passes), a proven-working mirror wins over a slower unproven one, duplicate mirrors no longer crowd out real alternatives, and link collection waits for the working mirrors that arrive after the first dead burst.
- The provider's own User-Agent, cookies and video interceptor are now honoured by the player exactly as the provider supplied them, and the stream cache can no longer serve another link's bytes.
- The whole app now requests the display's highest refresh rate (up to 120 Hz where the phone supports it) for smoother scrolling.

## What's new in v2.1.86

- WARP Mode is removed, along with its VPN engine and native libraries, so the app is smaller. Settings → Network keeps DNS over HTTPS, External Player Proxy, WebView Proxy and AntiDPI Mode.
- Profiles are removed. There is now one library, one provider selection and one set of settings for the account — the data that was active stays exactly as it was, including your library, watch progress, providers and account sign-in. Repositories that were hidden in a profile are visible again (their providers stay off until you turn them on).

## What's new in v2.1.85

- The Home hero now shows the selected provider's latest and trending releases — movies and web series together. It is built from that provider's own latest/trending sections (however the provider names them: Latest Movies, New Releases, Trending Series, Recently Added and similar), taking titles from each such section in turn so neither movies nor series fill the whole hero. Providers without a latest/trending section fall back to their first feed titles. Every hero title is real provider data; nothing is invented.

## What's new in v2.1.84

- Movies4u-style direct-file titles play again: when several mirror servers are probed before play, a mirror already proven working now wins over a slower first mirror that turns out to be dead, and a dead mirror (404) moves straight to the next server instead of re-resolving the same dead link.
- Codec support widened: the FFmpeg audio extension now also decodes TrueHD, FLAC, ALAC, AMR and mu-law/A-law PCM, so those audio tracks are selectable instead of silent. AC-3, E-AC-3 (including Atmos) and DTS were already covered.
- Playback no longer sits frozen when a decoder cannot advance an encode: a frozen position with data buffered ahead is now detected and recovered to another server, and HEVC/AV1/10-bit encodes are ranked below the same title's H.264 encode when both exist (they still play when there is no alternative).

## What's new in v2.1.83

- The player loading ring now counts smoothly and evenly from 1% to 100% before the video is revealed, instead of sitting at 1% while the link resolves and then jumping straight into playback. Playback itself is not delayed behind the ring.

## What's new in v2.1.82

- HDHub4U-style direct-file providers play again: the app no longer stops collecting mirror servers after the first burst (which is often only dead servers) — it gathers enough mirrors first, and playback recovery re-resolves the full mirror list instead of retrying the same dead links.

## What's new in v2.1.81

- Settings → Network now has working WARP Mode and AntiDPI Mode. WARP registers an anonymous Cloudflare device and routes traffic through a real WireGuard VPN tunnel (Android asks for VPN permission the first time). AntiDPI sends the app's traffic in small fragments so ISP hostname blocking cannot match it, without a VPN.

## What's new in v2.1.80

- The app opens much faster: the splash no longer holds for a fixed three to six seconds — it shows only briefly and opens as soon as providers are ready (Home already paints instantly from its on-device cache behind it).
- Provider icons arrive immediately: they are warmed as soon as the provider list loads, travel on their own priority lane instead of queuing behind poster rows, and no longer trigger a pointless online icon search for every icon that already has a real approved/repository icon. Icon centring is cached instead of re-scanned for every row.
- The update check no longer competes with cold-start loading; it runs a few seconds after opening.

## What's new in v2.1.79

- Details pages open much faster: cached and prefetched titles appear instantly, a fresh tap shows the banner and title as soon as the provider replies (cast and episode photos fill in right after instead of holding the whole page grey), and a slow provider shows what is already known after a few seconds rather than a long grey loading screen. The banner paints the poster immediately and upgrades to the wide backdrop once it loads.
- Background prefetch now covers the hero and the first two Home rows, so more titles are ready before they are tapped.

## What's new in v2.1.78

- Smoother playback: the player now keeps a much larger buffer cushion ahead of the playhead (matching the stock Media3/CloudStream minimum) while keeping the same fast start, so brief network dips no longer turn into rebuffering and adaptive quality can step down and up smoothly instead of stalling.
- The on-disk stream cache is now actually used by the real play path (it previously never attached in a session), so seek-back, replay and recovery serve already-fetched segments from disk instead of re-downloading them; signed segment URLs are recognised across token changes, and a cache fault can never break playback.
- Decoder fallback is on: if the first-choice decoder cannot handle a stream, the next decoder is tried instead of restarting playback.
- Slow-but-alive segment hosts no longer kill playback at the old 10-second read timeout; the player waits out dips, with the stall watchdog still bounding a truly dead stream.
- A quality pin or resolution cap from a previous title no longer leaks into the next title's adaptive selection.

## What's new in v2.1.77

- New Settings → Network menu. DNS over HTTPS (the same real encrypted-DNS setting, previously "Secure DNS" in General) now lives there — it is still the only DNS option, with the same resolvers and the same saved choice.
- External Player Proxy (Network, off by default): when on, a stream opened in an external player (VLC, MX Player, JustPlayer) is served through a local proxy inside the app, fetched with the app's DNS over HTTPS and the link's own headers (Referer, Cookie, User-Agent), with seeking (Range) and HLS playlists handled through the proxy. When off, external playback works exactly as before. DRM streams still cannot be used by external players.
- WebView Proxy (Network, off by default): when on, extractor WebView traffic is routed through the same local proxy, so its DNS also follows the DNS over HTTPS setting. If a device's WebView does not support a proxy, the toggle stays off and the app says so instead of pretending.
- WARP Mode and AntiDPI Mode are shown in Network as not available in this build: they need native tunnel/bypass engines that are not included yet, so there is no switch that pretends to turn them on.

## What's new in v2.1.76

- Search results are now ranked by how well the title matches what you typed, in both Home provider search and the bottom Search tab: an exact title match comes first, then titles starting with your search, then titles containing it (whole-word matches before partial ones), and only then similar or other results. Case, punctuation and extra spaces no longer matter ("Spider-Man", "spider man" and "SPIDER MAN" are the same search), and a title that is your search plus only its year (for example "Dune (2021)") counts as an exact match. Results that match equally well keep your provider order, and each provider's own order inside that, so nothing jumps around as providers answer.

## What's new in v2.1.75

- Search is fast now: bottom Search streams each provider's results in as that provider answers instead of waiting for every provider (and a full retry round) before showing anything, known titles and recent results paint instantly as you type, and repeat searches are served from a short cache instead of re-searching every provider. Home provider search is repo-scoped and cached the same way. A provider that fails is retried once in the background while results already on screen stay.
- Filter, genre and cast pages load much faster: catalogue sections are scanned in parallel instead of one at a time (providers that require sequential loading keep their exact sequential behaviour), details proof runs behind the scanning instead of blocking it, titles already known on the device paint instantly, the section list is cached, and opening a title prefetches the search behind its first genre and cast names so tapping them paints proven results at once. Search-tab Filter keeps searching all ON providers; Home Filter and genre/cast stay with the selected/details provider only.
- Popular Searches now shows real popular titles from provider feeds (trending first) instead of provider names, and the "Browse All" heading is gone.
- Fewer "Untitled" cards and grey posters: titles/posters providers carry inside their item payload are recovered at the source, a title already known on one screen heals the same title on another, relative poster URLs resolve in all-provider search too, escaped/space-bearing poster URLs are cleaned, and hotlink-protected posters get the provider site as Referer when the provider supplies none. No title or poster is ever invented.
- Provider icons are the real approved icons everywhere: Search, Library, Details, Downloads and Settings → Providers now receive the provider's repository icon (for example Castle TV no longer shows a letter tile in Search while Home shows its real icon). The letter tile remains only when no real icon exists.

## What's new in v2.1.74

- Home paints instantly from a per-profile disk feed cache (stale first, refreshed behind), partial sections are cached as they arrive, failed sections retry in the background without holding the feed, the next providers prefetch after Home settles, and posters for every rail warm in stages.
- Details reveal together: banner, name, cast and description appear in one frame after loading (bounded, with a locked hero image); suggestions load after, below. Home hero and first-rail details prefetch in the background, and a title's repository identity now rides into Details and play.
- Faster play: the open Details page prefetches its Play links in the background, candidate probing races with an 800 ms bound, server speed checks are capped at 400 ms, link collection grace is shorter, and total link resolution has a deadline that scales with the timeout setting (45 s at the default). Mislabelled stream types (for example a VIDEO link that is really HLS) are now detected from the URL.
- Back behaviour: double-back-to-exit resets on any navigation with a short cooldown after switching screens, Providers opened from Settings backs to Settings, Downloads backs to the Settings hub, pending navigation settles before Back acts, and Back during a play starter cancels it.
- The selected provider is never overwritten by a fallback: a saved provider that is temporarily absent is remembered and restored when it returns.
- When a provider gives no recommendations, the Similar row falls back to same-provider titles of the same type/genre.
- Signup date-of-birth typing fixed: auto-inserted slashes no longer misplace the cursor and scramble the year.
- Player loading percentage now counts evenly from 1 to 100, mapped from real loading progress (buffering, tracks, buffered-ahead, playing, first frame).

## What's new in v2.1.73

- SonyLIV now always sits immediately after Hotstar/JioHotstar in the Home provider tabs and the Select Provider list. SonyLIV is an outer provider and Hotstar lives inside another provider, so repository order alone could not place them together; the app now applies this ordering rule by name (the provider itself is not bundled in the app and only appears if you add a repository containing it). Every other provider keeps your dragged order, or the repository default order after using Default order.

## What's new in v2.1.72

- Providers whose streams are DRM-protected DASH (such as SonyLIV) can now play: the player understands ClearKey-protected streams, and Widevine/PlayReady streams with a license URL, instead of reporting that no playable link was found. Downloads and external players still cannot use DRM streams.

## What's new in v2.1.71

- When a video link fails and the player is recovering on the next link, it no longer sits black with a play button at 00:00 as if it were paused. It now shows the loading spinner while recovery runs, and tapping during buffering pauses properly.

## What's new in v2.1.70

- Inner providers (Netflix, Prime Video, Hotstar, Disney+, Marvel, Star Wars, Pixar and Rogmovies) now show their approved original icons immediately, exactly as picked in the preview — no waiting for an online search and no letter tile.
- Outer providers now use the icon from their repository JSON first, with the online icon search kept as the fallback if the JSON has no icon or it cannot be loaded.

## What's new in v2.1.69

- The Details page top image no longer changes in front of you: it used to show the poster first and then swap to the wide backdrop when loading finished. Now the top image loads together with the title, description, cast and episodes — one loading shimmer, then everything appears together, and the image never swaps afterwards. If a provider is very slow, the poster appears after a few seconds and stays, so the page never hangs blank.

- Provider icons from online search actually arrive now. The search no longer asks Google first (its page returns no results to the app — that wasted the first attempt for every provider and helped trip the other search engine's rate limit); DuckDuckGo is asked first and Google only as a last resort. A rate-limited or failed search is retried once and is no longer remembered as "no icon" for three days, so one blocked moment cannot hide a provider's icon — and icons wrongly remembered that way in the last build are searched again straight away.
- Two matching mistakes are fixed: Netflix was rejected as a blocked site because "netflix.com" contains "x.com", and a short fragment of a name (like "rog" in rog.asus.com for Rogmovies) could be trusted as the provider's own site. Hosts are now matched properly and the best match wins, so 4K HDHUB gets its own site's icon, not HDhub4u's.
- Known brands (Netflix, Hotstar, Prime Video, Disney+, Marvel, Star Wars, Pixar and more) show their real icon immediately while the search runs, instead of sitting on a letter tile waiting for it.

## What's new in v2.1.68

- Provider order can now go back to default: the Select Provider sheet has a new "Default order" button. Tap it and your own arrangement is cleared, so providers return to the order they come in from the repository (the JSON order, with inner providers grouped) — on Home, Search, Library and Settings. The reset syncs to your account like a reorder, so your other devices return to the default order too. Dragging providers into your own order still works exactly as before.
- Providers you have not arranged yourself now follow the repository order instead of A-Z, so a freshly added repository shows its providers in the order its JSON lists them.

## What's new in v2.1.67

- Every provider's icon now comes from an online search by the provider's name (Google first): the app searches for the provider, finds its official site and adds that site's real original icon automatically. The icon is no longer taken from inside the provider, so a newly added provider gets its correct icon without an app update. If search finds nothing trustworthy, a known brand's official icon is used, and the coloured letter tile is only the very last fallback — never a wrong icon.
- Provider icon and name now show together everywhere the provider name appears: Home tiles and under the ZAYN PLAY wordmark, the provider picker, Search, Library, Details, Downloads and Settings → Providers — the same icon on every page.
- Provider icons are no longer clipped by their square tile (Disney+ was cut off at the edge): the full icon now fits inside the tile, centred with even padding.

## What's new in v2.1.66

- The Home header now shows the current provider's name in small text with a red-orange dot, right under the ZAYN PLAY wordmark. Tap another provider icon tile and the name changes to that provider. It shows on phone and TV, in Dark and Light.
- Provider icons sit properly centred in their square tiles: uneven padding around a fetched icon (Netflix especially) is trimmed and the icon is re-centred so it fills the tile neatly instead of looking off-centre.
- If a provider's icon cannot be found the direct ways, the app now searches online for that provider (Google first), finds its official site and adds that site's real icon automatically — so a newly added provider gets its original icon without an app update. The coloured letter tile is only the last fallback.

## What's new in v2.1.65

- Home provider tabs are now square original-icon tiles instead of name chips: tap a tile to load that provider, the selected tile carries a ring, and the provider name still shows in the search hint and the provider picker. Icons are the real ones — known brands (Hotstar, Netflix, Prime Video, Disney+, Marvel, MX Player and more) show their original brand icon fetched online, other providers show the original icon from their repo, and any provider added later gets its own site icon fetched automatically. If no icon can be found, a coloured letter tile shows instead. The provider picker list shows the same icons.

## What's new in v2.1.64

- Seeking no longer restarts the video from the beginning on many providers: a seek made while the stream timeline is not seekable yet is now queued and applied the moment it becomes seekable instead of landing at 0, the player keeps 30 s of back-buffer and a small seek tolerance (like CloudStream) so backward seeks land from buffer, and after a seek error every recovery retry now resumes at the seek target instead of losing the position and restarting at 0. Stale duration from the previous title can no longer poison the resume position either.

- MovieBox and similar providers play again: the proven raw-link attempt runs first again instead of after a forced reload that could eat the whole play budget, a slow fallback leg no longer cancels the remaining attempts, rate-limited (429) providers are no longer hit with extra retry legs, and if the shown MovieBox variant returns no links the other MovieBox variant is now tried automatically. Play also resolves providers exactly like Home/Search/Details (same repo, on-demand load), signed `t=` links are no longer probed before play, fast error responses no longer rank as fast servers, and recovery no longer abandons untried servers when probing is slow.

- Details page loads faster and together: the same title is no longer fetched twice at once (a background title probe and your tap now share one provider load instead of competing), the details fetch starts before library/progress reads, and cast photos warm up with the page. While title, description, cast, genre and episodes are still loading they now show one matched shimmer skeleton in the real layout shape and swap to the real content together in the same frame, instead of blank gaps popping in one by one. Poster, Play and anything already known still paint instantly.

## What's new in v2.1.63

- The Z inside the app icon is a little smaller again (it was made too big in v2.1.62), everywhere: launcher icon, Home top-left, splash, update screen and popup, login/sign-up/OTP, profiles, the GitHub README logo, the website and the OTP email. The dark tile and everything else are unchanged.
- The player watermark now uses exactly the Home header colours: ZAYN in white and PLAY in the same pink-to-red-to-orange gradient. Size, position and opacity are unchanged.

## What's new in v2.1.62

- The Z inside the app icon is bigger everywhere: launcher icon, Home top-left (now sized to match the profile picture), splash, update screen and popup, login/sign-up/OTP, profiles, the GitHub README logo, the website and the OTP email. The dark tile stays as picked (not transparent) and everything else is unchanged.

## What's new in v2.1.61

- Icon preview design 1 "iOS Classic" is now the icon style everywhere: Settings menus and inner pages, category chips, the navbar (Home orange-red, Search magenta, Downloads teal, Library blue, Settings yellow) and every other gradient icon/letter tile in the app use the preview's vertical two-tone gradient with the top highlight, coloured shadow and white glyph. Backgrounds, layout and the player are unchanged.

## What's new in v2.1.60

- New whole-app theme from the Settings preview: design 6 "White iOS" is now Light mode and design 9 "Black Glass" is now Dark mode — background gradient and glow, frosted glass cards, chips, sheets and dialogs, the floating navbar (white pill with black active tab in Light, dark glass pill with white active tab in Dark), text and divider colours, glossy icon-tile gradients, avatar ring, badge and the green switch all match the two picked designs on every screen. The colourful navbar icon tiles and the design 9 app icon stay as picked.

## What's new in v2.1.59

- Navbar icons are back to the brighter selected colours (Home pink/red, Search purple, Downloads green, Library blue, Settings orange) in the Settings-style gradient tiles. The design 9 app icon stays everywhere else.

## What's new in v2.1.58

- New app icon everywhere (icon preview design 9, "Dark Gradient Z"): dark tile with a bold pink-to-red-to-orange gradient Z — now the launcher icon and the logo on Home, login, sign-up, OTP, splash, profiles, the update screen and popup, the OTP email, the website and this README.
- Home header wordmark no longer sits on a gradient background tile: ZAYN is white and PLAY carries the pink-to-red-to-orange gradient, beside the new icon.

## What's new in v2.1.57

- Home header wordmark now sits on the selected pink-to-red-to-orange gradient background tile with white ZAYN PLAY text, beside the transparent logo artwork.
- Navbar icons use the brighter selected colours: Home pink/red, Search purple, Downloads green, Library blue and Settings orange, in the same Settings-style gradient tiles on every screen.

## What's new in v2.1.56

- Navbar icons are now colourful like Settings: every tab (Home, Search, Downloads, Library, Settings) carries the same gradient icon tile as the Settings menus, in the colour that page already uses elsewhere, on the same floating pill bar in Dark and Light.

## What's new in v2.1.55

- Settings category chips now sit side by side in one line that scrolls sideways, instead of wrapping into two lines.
- Settings header no longer slides under the status bar when scrolling, so the title never overlaps the clock and status icons.
- Player watermark now shows the ZAYN PLAY name only, without the play badge before it.
- Video links: a play that found zero links (for example Castle TV returning no links for its data) now retries once with a genuinely fresh page load instead of the cached one — an expired data link can regenerate instead of repeating the same dead data — and, for movies only, once with the title's own page link. Movie Play also passes the details data it already has instead of re-loading the page.

## What's new in v2.1.54

- Home header: the previous transparent logo artwork is back in the corner (white in Dark, black in Light, no tile), with ZAYN PLAY beside it in the app's own UI text colours.
- Player reliability: fixed the recurring play/drag/options failures at their proven roots — player controls now rebind to the current engine after an activity recreate (they silently talked to the released old player), lock/panel/track state no longer leaks into the next play, a stale error overlay clears when playback is running, recovery is cancelled on exit/new play so an old title can never resurrect or overwrite a new one, slow resolves get a budget that matches the stream-timeout setting, recovery probing is time-bounded, and a drag made while loading/recovering is queued and applied instead of dropped. Player look and icons unchanged.

## What's new in v2.1.53

- Settings now matches the approved preview exactly: larger 46dp gradient icon tiles with outline glyphs, four wrapping category chips, circular Dark/Light toggle, solid grouped list card and floating pill navigation in both Dark and Light.
- New logo (preview design 14, White + Red-Gold) on the Home header and the player watermark: red-gold play badge, white ZAYN, red-to-gold PLAY. The player itself is back to its old transparent look and icons.
- Player pinch zoom now works: two fingers zoom the video up to 3x with a live percentage, pinch back or tap the resize button to reset; a pinch no longer triggers a stray seek or volume jump.

## What's new in v2.1.52

- **One design language everywhere** — the Settings hub look from v2.1.51 (grouped rounded lists, colourful gradient icon tiles with bold glyphs) now runs through the whole app: Home, Search, Library, Details, Providers, Downloads, Login, Profiles, Settings sub-pages and the player panels all share the exact same tile colours and row style. Backgrounds stay black-and-white Dark/Light as before, with the Dark/Light toggle still at the top-right corner of Settings. The profile card now shows a blue verified tick beside your name, and the profile picture fills its circle exactly, centred with a single clean ring.

## What's new in v2.1.51

- **New Settings look** — the Settings hub now uses the grouped iOS-style list from the theme test: a large title, a horizontal profile card, category chips and menu rows with their own colourful gradient icon tiles. The app itself stays black-and-white Dark/Light exactly as before, with the Dark/Light toggle still at the top-right corner — no glass themes were added.

## What's new in v2.1.50

- **Player click/seek error fixed** — clicking in the player (seek, play/pause, speed, subtitles) could bring up the "Playback error" overlay even while the video was playing or recovering: a stale dead-session flag refused those controls, and the player screen painted the error from that refusal alone. The flag now clears when recovery starts and when a frame renders again, and the overlay only shows on a real final failure. Picking a subtitle (or Off) also re-fetched the stream without the server's required headers/token, which errored on protected servers — it now rebuilds through the same authenticated path as play and resumes buffering streams instead of leaving them paused. A seek made while the video was still loading was queued, ignored, and then applied stale during a later recovery; it now applies to the loading video once, and stale queued seeks are cleared when playback resumes.

## What's new in v2.1.49

- **Slimmer bottom navigation** — the navigation bar is now the compact Slim Pill design: lower and thinner, with the white selected pill sliding smoothly from one tab to the next instead of jumping.

## What's new in v2.1.48

- **Sign-up OTP fixed** — creating a new account never sent the verification code: the app sent the mobile number under a field name the server does not accept, so every sign-up code request was rejected before any email was sent (login was unaffected). The app now sends the correct field, and the server also accepts the old field name, so sign-up works even on older installed builds once the server update is live.
- **Date of birth slashes appear automatically** — typing your date of birth on the sign-up form now inserts the slashes for you as you type (DD/MM/YYYY), instead of expecting you to type them on a number keyboard that has no slash key.

## What's new in v2.1.47

- **About the developer** — Settings → About now opens with a poster-style developer card: photo, name and a short introduction, followed by tappable tiles for Facebook, Instagram, X (Twitter), Threads, both GitHub accounts, the Zayn Play website and the app email. The page follows the app theme exactly — black with white text in Dark, white with black text in Light — and the version and disclaimer options are still there below.

## What's new in v2.1.46

- **Duplicate providers show once, play starts faster** — turning ON both variants of one provider family (for example MovieBox and MovieBoxIN) no longer shows two Home tabs or searches the same catalogue twice; one tab shows, like CloudStream, and turning it OFF in the repo list brings the other variant back. Play also starts sooner after the tap: the app no longer waits a fixed 3.5 seconds after the first playable link arrives, server speed checks no longer wait for the slowest server, and the top servers are checked in parallel instead of one slow server at a time. The manual server list and downloads still collect the full server list.

## What's new in v2.1.45

- **Rate-limited servers recover properly** — when a server answers HTTP 429 (too many requests), the player no longer retries the same link and every quality on the same host immediately, which only made the limit worse. It now moves straight to a different host when one is available, otherwise waits and re-resolves fresh links once, and then honestly reports that the server is rate-limiting. Signed links using `sign=` are now recognised as signed, so they are no longer probed before play (spending server quota) or cached for reuse after they die.

## What's new in v2.1.44

- **Player quality and audio language update live** — the quality chip under the title in the player now follows the real playing resolution, so when an adaptive stream switches itself from 480p to 720p the chip updates on its own instead of only changing when you pick a quality manually. The selected audio language (for example Hindi, English or Bengali) is now shown next to it in the same lower-left area and follows your audio pick immediately.
- **Repo providers stay ON and reach Home** — some providers turned themselves OFF right after being switched ON and never appeared on Home, even though the same repo works in CloudStream. When a plugin's name and its provider name differed only by spacing, case or punctuation, switching it ON expanded to the provider name on the same stored row and then deleted that row as the old plugin-name row. Provider state writes now move the row to the exact provider name, and deleting the old plugin-name row can no longer delete the provider's ON row, so ON stays ON and the Home tab appears.
- **Details long-press menu** — press and hold the Play button, a season, or an episode on the Details page and a menu opens with Play, Play in external player, Start from beginning (when resuming), Download, Add/Remove from library and Mark as watched, the same options as long-pressing content in a list. External play opens that exact movie or episode in your chosen external player (VLC / MX Player / Just Player) without changing your player setting.
- **Profile search isolation** — search now only searches the current profile's providers. A repo that belongs to another profile (or was deleted in this profile) no longer appears in Home tabs, provider lists or all-provider search, switching profiles clears the previous profile's search results, title pool, feeds, filter caches, library and progress from memory, and a profile bundle that somehow carried another profile's providers ON is repaired on switch.

## What's new in v2.1.43

- **Season episodes play the right episode** — opening season 4 episode 1 no longer plays season 1 episode 1 (and episode 2 no longer inherits season 1 episode 2's resume and watch state): episode identity now carries its season everywhere, the link-resolving fallback picks the exact episode you tapped instead of the series' first episode, and the year shown on Details and in the player follows the selected season's real air year instead of always showing the first season's year.

- **Download progress fixed, HLS downloads much faster** — HLS downloads no longer sit at -1% with no total size and a dead progress bar: the percentage is the real segments downloaded out of the total, downloaded MB counts in-flight segment bytes, and the total MB is shown (marked ~ while it is estimated from measured segment sizes or the stream bandwidth) until the exact size lands at completion. Segments now download six at a time instead of one by one, resuming shows its real percentage immediately, direct downloads whose server sends no size are probed for the real total, and the Downloads screen refreshes progress live. The player Resize Zoom icon is now clean corner brackets matching the other icons, and no player button, tile or chip turns white when tapped — everything stays smoked glass.
- **Login code on WiFi, posters and titles** — the login/OTP and sync connection now uses the same Secure DNS as provider traffic (with connection retry), so the code sends on WiFi networks whose router/ISP DNS could not reach the login server while mobile data worked. Posters resolve through Secure DNS too, no longer request AVIF images the phone cannot decode, and larger HD posters are accepted, so photos that stayed grey now paint. Home and Browse sections, the all-provider filter scan and blank-title healing all run with wider parallelism, so content, photos and titles load faster on every provider.
- **Faster, more reliable play start** — playback no longer waits for a provider to finish resolving every server after playable links are already found: a short grace window collects the alternatives that arrive right behind the first link, then play starts instead of waiting out the full timeout (and its retry) on providers whose later extractor stages hang. A background link-warming job no longer competes with a real play for the same provider, stream validation probes use a tighter budget, and if the probe budget runs out with untried servers remaining the first untried server is tried instead of erroring after a long wait.
- **Bigger app icon** — the launcher icon now shows the original logo artwork itself, large inside the icon with the ZAYN PLAY text much bigger and far less empty space around it, on the original dark tile gradient. The artwork stays inside the adaptive-icon safe zone, so no launcher shape crops the antenna, frame or orbit.
- **Download quality honoured, downloads tougher** — an HLS download now fetches the variant matching the quality you picked (exact height, otherwise the best at or below it) instead of always the highest-bandwidth variant, so a 420p pick no longer downloads the 1080p file; with no quality chosen it takes the smallest variant, never the largest silently. Segments retry up to three times with backoff, one failed segment no longer cancels the rest, finished segments are kept so a retry only fetches what is missing, every segment's received size is checked against its declared size before it counts as done, slow servers get a longer read window, and a direct download stops instead of streaming far past its known size. Play start is also hardened: link resolving that returns early is fully stopped and never cached as a complete server list, background link warming is stopped before a real play resolves, and tapping seek or resume while a video is still loading no longer shows a false "Playback error".

- **Smoked Black player, exact preview** — the player now matches the picked Design 3 preview same to same: the exact preview icons inside the player (lock/unlock, back chevron, play/pause, circular 10-second seek, Next, CC, Audio, HD, Episodes, Speed, Resize, External and Info), every button press shrinking like the preview, and no button ever turning white when tapped or while its popup is open — every button stays smoked glass. Every option popup opens exactly like the preview — a compact smoked-black popup at the bottom-right rising from its button with the preview animation, uppercase header, grey selected row and check mark — including a new Speed popup with 0.5x to 2x. Resize cycles Fit, Fill, Zoom and Stretch with the preview icon changing each tap and no popup. The brightness/volume indicator and toast match the preview position, size and icons.

## What's new in v2.1.42

- **App icon fixed** — the launcher icon now uses the padded logo (wide inner padding inside the tile) inside the safe zone, so the whole logo (antenna, TV frame, ZAYN PLAY and orbit) is visible on the home screen with nothing cut off at the sides. The Home header logo is transparent with no tile or circle, blending into the screen background — white artwork in Dark mode, black artwork in Light mode — exactly the same size as the profile icon. The same transparent logo is used on the splash screen, login and profile screens, the Settings update screen and the update popup.
- **Smoked Black player** — every player button, popup and panel now uses the smoked-black glass design: deep black translucent glass with a fine white border and white icons, strictly black-and-white with no colour. Popups rise smoothly into place, the centre play/seek buttons sit in matching glass circles, and the brightness/volume drag indicator is a smoked glass pill whose level and percentage glide smoothly. Seek and speed feedback use the same pill.
- **Faster loading everywhere** — search starts sooner, blank titles heal with more parallel workers and quicker retries, and a seek that briefly resumes then fails on the next segment still recovers at the exact seek position instead of showing the playback error. Posters load faster too: hero artwork is warmed at its real size, prefetching carries the provider headers hotlink-protected posters need, recommendation posters warm in parallel instead of one by one, the poster memory cache is doubled so scrolling back paints instantly, a failed poster retries in under a second, and the player opening backdrop now decodes at full 1920px. Provider sections and the all-provider filter scan with wider parallelism, while sequential providers keep their required delays. Filter search and details genre pages paint much faster: already-proven results show immediately instead of waiting for metadata checks, proven metadata is reused across filter visits, re-opening the same genre or filter paints instantly from a short-lived cache while fresh results merge in behind it, and result sorting no longer re-parses years for every comparison.
- **iOS-style motion** — screen changes, tab switches, popups, the dock pill, hero crossfade, poster fade-in and player controls now use fast iOS-style easing and spring physics, so the whole app feels smoother and quicker with no layout change.
- **Resize icon shows the mode** — the Resize button still never opens a popup; each tap cycles Fit, Fill and Zoom as before, and the button icon itself now changes to match the current mode.
- **Lighter app** — the player now carries only the 33 icons it actually uses, with identical artwork, instead of the full material-icons-extended library (over 11,000 icon classes). The app is several megabytes smaller and starts with less code to load, with no visual or behaviour change.

## What's new in v2.1.41

- **New player loading screen (Glass Ring)** — while a video opens you now see the title artwork full-screen in high resolution with just the title and a small glass ring below it. The ring's centre is transparent and shows the real loading percentage in the middle, based on actual loading steps (buffering, tracks, buffered ahead, playing) up to 100% when the first frame appears. The old "Building player…" text is gone.

- **Seek playback error fixed** — seeking early in a video, backwards, or within 30 seconds of a previous hiccup no longer drops straight to the "Playback error" screen when earlier start-up retries were already spent. A seek now starts a fresh bounded recovery at the exact seek position (same server first, then the next server), and seek fetch failures show the real network reason instead of the generic message.

- **Smoother, faster-feeling app** — screen changes, tab switches, the bottom-bar pill, posters, popups and player controls now animate on short, smooth timings, and the loading shimmer/halo/level animations no longer recompose the screen every frame. Lists reuse item layouts and gradient brushes are cached, so scrolling and switching feel quicker with no visual change.

- **New logo everywhere** — the new TV Orbit Clean logo (glossy tile, TV frame with antenna, ZAYN PLAY and orbit swoosh) is now the app icon and appears on Home, login, sign-up, Who's watching, splash, the update screen and popup, the OTP email and this README, in high resolution. On Home and the splash (and login/update) Dark mode shows the white logo and Light mode the black logo, shown whole with no round crop cutting its sides. Settings → About shows no logo. The old round logo is removed.

## What's new in v2.1.40

- **New Details page (Cinematic Hero)** — a big backdrop with the type badge, title and year/rating/genres on the image, Play directly below it, then Plan to Watch / Download, the provider, and tag chips grouped under Quality, Genre and Language, followed by the synopsis and cast. The Play button stays in exactly the same place while loading — it no longer jumps down when loading finishes.
- **Series Details (Cinematic Hero + thumbnail episode list)** — series pages use the same hero with a SERIES badge and season count, a Continue S1 E3 Play button with a watched progress bar when resuming, Download Season, season selector pills, and a thumbnail episode list (episode image, title, runtime, synopsis, watched tick/progress and a per-episode download button), followed by the provider, tag chips, synopsis and cast.
- **Year filter is exact** — picking a year (for example 2026) in the Home Filter, Search Filter or a details year page now shows only proven content from that year, first. Other years and unknown-year titles no longer mix in before it.
- **Update and Test all repos** — the Providers page now has an Update button that manually refreshes every repository and downloads newer plugins right away (even while automatic updates stay on), and a Test all repos button that tests every provider and shows the results.
- **General Settings cleaned up** — the "Open downloads" row is removed from General Settings. General now opens with Secure DNS, then Battery settings, Clear watch history and Reset settings, then the full Home & posters section, then Downloads, with Cache as the very last section. Download quality and Wi-Fi only downloads stay in General, and the Downloads page itself stays on the bottom navbar.

## What's new in v2.1.39

- **Cache options in General** — the Cache menu is removed from Settings; buffering, disk buffer, clear cache and cache sizes now live in General, so nothing is lost.
- **Subtitles and Gestures in Playback** — the Subtitles and Gestures menus are removed from Settings; all their options now live inside Playback, so nothing is lost.
- **Downloads options in General** — the Downloads menu is removed from Settings; open downloads, download quality and Wi-Fi only downloads now live in General. The Downloads page itself stays on the bottom navbar.
- **Dark/Light toggle in Settings** — a Dark/Light switch now sits at the top-right of Settings, Dark by default, and syncs to your account. The Look menu is removed; its layout, poster and Home-row options moved into General, so nothing is lost.
- **Settings redesigned** — Settings now opens with your Account card (photo, name and email) in the centre and exactly nine menus in clean cards: Profiles, General, Providers, Playback, Preferred Media, Language, Update, Backup & Restore and About. Inside every menu each option is its own card with value pills and ON/OFF switches, in both Dark and Light. All existing options remain, each in its place.

- **New Repositories section** — repositories list with totals, provider/ON counts, "+" and Add Repository, per-repository Edit and Delete; inside a repository: All providers ON/OFF, provider search, category list with counts including NSFW, and clean provider rows with ON/OFF switches.

- **NSFW category in repositories** — the category list inside every repository now includes NSFW, and providers of that type are counted and filtered under it correctly.
- **All providers ON / OFF per repository** — every repository page now has All providers ON and All providers OFF buttons at the top, above the category list, so a whole repository can be switched in one tap. The category list still filters what is shown.
- **Providers stay ON** — turning a provider ON no longer flips back OFF by itself while it downloads; every list refresh now respects the switch you just tapped.
- **Instant repository add** — adding a repository by link now completes immediately; its name, icon and provider list fill in right behind it instead of making you wait for the download.
- **Account restore fixed** — clearing the app and signing in again now restores your repositories, providers and the exact profile you left, without re-adding anything by hand. Repository add/delete also syncs to your account right away.
- **Splash loading dots fixed** — the five wave dots on the splash are no longer cut in half while they rise; they now show fully in both Dark and Light.
- **External player and Info back at the bottom** — those two buttons moved from the top row back into the bottom options row; the top row now keeps only Lock and Back.
- **Continue Watching remove fixed** — removing a title now clears it under every stored identity (including older blank-url rows) and stays removed after sync, instead of some cards coming back.
- **Clearer Watch Now button** — the hero Watch Now / Resume button is now high contrast in both Dark and Light, with a solid black/white gradient, bold text, border and shadow, so it stays easy to read over any poster.
- **Equal header boxes** — the Home profile picture box is now the same size as the logo box.
- **Bigger logo wordmark** — the ZAYN PLAY wordmark inside the round logo is now larger and easier to read on Home, login, Who's watching, the update screen and splash, in both Dark (white circle) and Light (black circle). The logo circle size itself is unchanged.

## What's new in v2.1.38

- **Original audio and resolution in the player** — the player now shows the real playing audio language and the real video resolution from the stream itself, updated the moment tracks are known, not the server's claimed values.
- **Filter results in seconds** — genre, filter and topic pages paint their first results immediately: provider search runs right after the matching sections, details enrichment can no longer hold the first paint, and a slow section is skipped to the back of the queue instead of freezing the page on Loading.

- **New login and sign-up design** — a clean black-and-white Editorial Lines design with the round logo, tagline, LOGIN / SIGN UP tabs, profile photo, name, email, mobile, date of birth and gender fields, and DESIGN BY SAMIM, in Dark and Light.

- **Stable details page** — the title, genre and rating areas keep their space from the first frame with loading placeholders, so the Play button no longer jumps while details load.

- **Real titles, faster** — contents no longer sit on "Untitled": a provider's literal "Untitled" is treated as a missing title and healed like a blank one, title healing runs faster with the current screen first, and stored titles repaint every page as soon as they load.
- **New splash design** — a clean black-and-white splash with a halo ring around the round logo, the tagline, wave loading dots and DESIGN BY SAMIM, in Dark and Light.

- **High-quality icons everywhere** — the app icon, Home logo, splash, login, Who's watching, update and email logos are redrawn at high resolution, sharp with no blur or pixelation in Dark and Light.
- **Playback errors recover by themselves** — if a video stalls, its link expires or a server fails, the app now retries the same server, then moves to the next server and fetches fresh links before ever showing an error. The error screen still explains the real reason with a Retry button.

- **Providers stay in their profile** — a repo added in one profile now appears only in that profile; your other profiles keep exactly their own providers.
- **Deleting a provider stays in your profile** — deleting a repo in one profile now removes it only from that profile; your other profiles keep their providers exactly as they were. Re-adding the repo brings it back.

- **Season, episode and movie downloads, clear and easy** — every episode has its own download button showing waiting/downloading %/done/failed, one tap downloads the whole season in episode order with overall progress, and movie download lets you choose the server and quality first. The Downloads page shows what is downloading now, queue positions and per-item progress bars.
- **Home logo colours fixed** — the round logo on Home now matches the preview: a white gradient circle with a black wordmark in Dark mode, and a black gradient circle with a white wordmark in Light mode.
- **Player buttons spaced out** — the player's bottom buttons now have comfortable gaps between them for a cleaner, more professional look.
- **Faster loading** — posters download in parallel with a bigger cache and prefetch, and genre/filter results stream in batch by batch while the full scan continues in the background.
- **Optimization and stability** — full audit: faster startup and provider pages, caches capped and Clear cache really clears them, no leftover update files, and crash/leak fixes across the player, providers and account sync.

## What's new in v2.1.37

- **Bigger logo wordmark** — the ZAYN PLAY wordmark inside its tile is now larger and easier to read on Home, login, Who's watching, the update screen and splash, in both Dark and Light. The tile size itself is unchanged.
- **Round logo** — the ZAYN PLAY logo is now a circle with a thin ring on Home, login, Who's watching and the update screen/popup, in both Dark and Light.
- **Gradient look** — a subtle black-and-white gradient now runs through the whole app: backgrounds, cards, buttons, chips, toggles, the navbar, headings, profile pictures and the round logo, in both Dark and Light modes.
- **Gradient app icon** — the launcher icon and the logo above now use a subtle charcoal-to-black gradient behind the white ZAYN PLAY wordmark.
- **Splash logo blends in** — the splash wordmark now sits directly on the background with no tile edge: white on black in Dark, black on white in Light.

- **Settings redesigned** — every Settings page now matches the Home design: black-and-white Dark and Light themes, rounded cards, clean rows with clear readable text, pill buttons, grouped menu cards and a circular back button with a centred title on every page.

- **Genre, cast and year pages find everything** — tapping a genre, cast member, year or alternate title on a details page now searches the provider's entire content, so all matching movies and series keep loading in, not just a few.

- **Filter in Search** — the same Filter (type, genre, year, language, quality, rating, sort) is now on the Search tab too, searching the entire content of all your providers. Results keep loading until every provider is fully searched, latest first. It also works together with your search text.
- **New bottom bar icons** — clean iOS-style line icons for Home, Search, Downloads, Library and Settings, with the selected tab shown brighter and bolder. No dots, no extra pill — just the icons.
- **Settings without middle pages** — tapping any Settings entry now opens its options directly. Option rows expand in place, Preferred Media shows every type with priority reorder controls, and Subtitles, Gestures, Cache, Backup, Restore, App log and Disclaimer all live on their parent page.
- **Profiles, Who's watching style** — Settings → Profiles now opens the Who's watching screen with big circular profiles; tap one to switch (PIN asked when locked), and Manage Profiles below lets you edit, make default, remove PIN, delete and add profiles. The default profile is always shown first.

## What's new in v2.1.36

- **Sub-profiles** — create unlimited profiles inside one account. Each profile has its own name and picture (pick a photo or choose from the built-in default avatars), an optional PIN lock, and its own library, Continue Watching and providers.
- **Who's watching** — a Who's watching screen lets you pick your profile when the app opens.
- **Open your way** — set a default profile to open automatically, or choose to be asked on every open.
- **Manage profiles in Settings** — go to Settings → Profiles to switch, add, edit or delete profiles.
- **Profiles sync to your account** — your profiles are saved with your account and restored after reinstall + login.

## What's new in v2.1.35

- **Home Filter** — a Filter button beside the Home search bar opens a panel to find content inside the provider you have selected: Type (Movie, Web Series, Video, Anime, Live TV, 18+), Genre, Year, Language, Quality, minimum Rating and Sort (Latest, Rating, A-Z). Active filters show as chips under the provider tabs and clear with one tap. Results load more as you scroll.

## What's new in v2.1.34

- **Real titles everywhere** — cards no longer sit on "Untitled": when a provider leaves a title blank, the app now reads the real name from the provider's own data instantly, and background healing covers the rest on Home, Browse, Search, Library, History and details.
- **Full details page** — rating, year, movie runtime, content rating, status (Ongoing/Completed/Coming Soon), genres, cast, synopsis, backdrop and next-episode date are shown whenever the provider supplies them; anything absent stays hidden, never faked.
- **Episode runtimes** — each episode shows its runtime (and air date and rating when supplied) beside the episode name.
- **Faster details** — details paint instantly from the card, refresh without losing your season, and recommendation posters warm up in the background.
- **Tap to explore** — on the details page, tap a genre, a cast member, the year, an alternate title, the Movie/Series badge or the provider name to open matching content from the same provider.
- **All categories, all content** — every category a provider offers now shows on Home (failed categories retry automatically), category rails and See All keep loading more pages as you scroll until the provider runs out, and posters that were blank (relative links, hotlink protection) now load.
- **Status bar visible** — the phone status bar (time, battery, notifications) shows again on normal screens in Dark and Light mode; the bottom stays full-screen with no strip, and the player still hides the bars for fullscreen video.

## What's new in v2.1.33

- **One clean splash screen** — a new black-and-white splash design (black in Dark mode, white in Light mode, with a wave-dots loading animation); no black screen and no second splash. Providers load while the splash shows, then the app opens ready.
- **Easy updates** — the update popup has Install and Later; Install downloads in the app with real progress, then the install screen opens automatically.
- **New icon everywhere** — the professional ZAYN wordmark icon is now on the launcher, Home header, login, splash and OTP email.
- **Selected provider in view** — Home opens with your selected provider tab scrolled into view, so it is never hidden off the side.
- **Dark, Light or System theme** — Settings → Look now offers Dark, Light and System; System follows your phone automatically and is the default.
- **Downloads in your Download folder** — finished downloads are saved in your phone's Download/Zayn Play folder, so you can find them in your file manager too. They still play offline in the app.
- **Long-press options on Home** — long-press any movie, series or Continue Watching card on Home and a small options popup opens right there: details, play, start from beginning, add/remove library, mark as watched, and Remove from Continue Watching (which now removes instantly and stays removed after sync).

## What's new in v2.1.32

- **New app icon** — a professional monochrome ZAYN wordmark icon with a play-button A, on a near-black tile.

## What's new in v2.1.31

- **Truly full-screen** — content now runs edge to edge behind the floating navigation bar, with no white or black bar below it in Light or Dark mode.
- **Profile photo syncs again** — your profile photo is saved with your account and comes back after reinstall + login, on Home and in Settings.

## What's new in v2.1.30

- **Providers restore for real after login** — reinstall, log in, and every provider you had ON comes back ON everywhere: Home tabs, the Providers page, and content loads. ON stays ON until you turn it OFF; OFF syncs too.
- **Real titles everywhere** — More Like This, search results, lists, Library and Watch History now show each title's real name instead of "Untitled" when a provider leaves it blank.
- **Black-and-white theme** — Dark mode (black, white text) and Light mode (white, black text), switchable in Settings → Look; new Spotlight Stage logo and floating pill navigation bar on every screen.
- **Arrange providers your way** — long-press and drag in the Select Provider list to set your own order; Home tabs follow it and it syncs with your account.
- **Readable popups** — the Select Provider list and long-press menu are less transparent, so text stays clear over posters.
- **Floating navigation bar** — the same floating pill bar on every screen, content full-screen behind it with no black band at the bottom.
- **New player options look** — circular glass buttons in a centered row; the selected option turns white and pops slightly bigger.
- **All player options, always visible** — the player's bottom options row no longer hides options behind an arrow. Every option (subtitles, audio, quality, episodes, speed, and more) is shown together by default, and the row is centered for a cleaner look.

## What's new in v2.1.29

- **Episodes and Next episode in the player** — open the episode list while watching, jump to any episode, or tap Next episode when it appears near the end. Real season/episode info, resume kept per episode.
- **Every setting checked, every setting works** — all 125 settings and options were traced end to end. Subtitle size/colour/style/position now really apply (and the player subtitle panel stays in sync), link reuse and Preferred Media do what they say, the external-player choice (VLC / MX Player / JustPlayer) actually launches, cache sizes display, Settings search finds inner options, and Reset settings no longer wipes your profile or account.
- **Settings pages match the app** — inner Settings pages now use the same cards, rows, spacing and typography as the rest of Zayn Play; your email displays cleanly on the hub and Profile.
- **Smoother everywhere** — screen transitions, shimmer loading, poster crossfades, faster lists, and profile photos that no longer stall the screen.
- **New: recent searches, clear watch history, default playback speed, remembered subtitle delay, delete-all-completed downloads** — plus custom sites are now included in backup and cloud sync.
- **Deep stability pass** — over 100 proven bugs fixed across downloads (they now keep running in the background with a proper foreground service), backup/restore, provider ON/OFF, login/session handling, search attribution, and crash/data-loss guards throughout the engine.

## About

Zayn Play is an extension-based streaming app. **The app itself provides no video sources** — content comes from providers (extensions) installed from repositories. Install a repository, turn its providers ON, and they appear as tabs on the home screen. Tap a provider's name to switch its whole feed.

- **No ads. No tracking.**
- **Phone-first** — built for your phone.
- **Always dark** — Smoky Noir dark theme throughout; there is no light mode.

## Features

### Discover
- **Provider tabs** — every provider you turn ON appears as a tab under the search bar; tap a name to switch its whole feed.
- **Two searches** — the Home search bar searches inside the current provider; the Search tab searches all providers at once.
- **Library** — Watching, Plan to Watch, Completed.
- **Continue Watching and trending rows** on Home.

### Player
- **Smart-Streams** — plays from the fastest server by default, with your preferred resolution and audio languages; or pick a server yourself.
- **ExoPlayer** — one player, with external player support (VLC / MX Player / JustPlayer).
- **Gestures** — double-tap left/right to seek (default ±10 s, changeable in Settings → Playback), drag to scrub, left side brightness, right side volume, single tap to show/hide controls. Plays directly in fullscreen landscape.
- **Picture-in-Picture** mini player.
- **Subtitles** — searched from Addic7ed, in your language.

### Your stuff
- **Downloads** — download to watch offline, with progress and a Downloaded badge.
- **Backup & Restore** — back up your whole setup to a file and restore it.
- **Cache control** — video and image caches are capped so they never pile up; one-tap Clear cache in Settings → Playback → Cache.
- **11 languages** — English, Bengali, Hindi, Marathi, Telugu, Tamil, Gujarati, Urdu, Kannada, Odia, Malayalam. English and Bengali are fully translated today; the other nine currently show the English interface while their translations are completed.

## Installation

### What you need
- An Android phone or tablet running **Android 8.0 or newer**.
- About **40 MB** of free space.
- Permission to install apps from outside the Play Store (your browser will ask once).

### Step 1 — Download the APK
1. Open the [**Releases page**](https://github.com/TheSMandal/zayn-play/releases).
2. Open the latest release (for example `v2.1.37`).
3. Download the APK file (for example `ZaynPlay-2.1.37-universal.apk`).

> You can also get the APK from the latest successful **Actions** run ("Build Zayn Play APK" → the `zayn-play-2.1.37` artifact).

Each release has five APKs: one universal APK (~38 MB) that works on all phones, plus one per device type (~27 MB each).

### Step 2 — Install it
1. Open the downloaded APK file.
2. If your phone asks, allow your browser to **"Install unknown apps"** (one-time permission).
3. Tap **Install**, then **Open**.

### Step 3 — First run: sign in
The first time the app opens you sign in (or create an account) on the native login screen — Log in / Sign up with an email OTP. The app opens straight to Home once you are signed in.
- **Language** — the app starts in English. Change it any time in **Settings → General → App Language**.
- **Profile** — your profile starts as the default name "Zayn". Set your name and photo in **Settings → Profile**.
- **Providers** — see Step 4 below.

### Step 4 — Add providers (this is how you get content)
Home starts empty — that is normal. The app only shows content from providers you turn ON, and no repository is built in — you install only the ones you want:
1. Go to **Settings → Providers**.
2. Add a repository by shortcode or `repo.json` URL — for example **Phisher** (BanglaPlex, MovieBox, YTS and more), **NetMirror** (Netflix, Disney+, Hotstar, Prime Video) or **Megix** (Bollyflix, MoviesDrive, VegaMovies and more).
3. Tap the repository to see its providers, and turn the ones you want **ON**.
4. Go back to **Home** — each provider you turned ON is now a tab under the search bar. Tap a tab to see its feed.

### Step 5 — Watch
Tap any title to play it. It starts from the fastest server at your preferred resolution and audio language. Use **Server** in the player to pick a different source, **Subtitles** for subtitles, and **Downloads** to save it for offline.

## Updating

When a new version is released:
- Open **Settings → Update** and tap **Check for updates**.
- Or wait for the auto popup on launch, which shows what's new in the update.

The update downloads the new APK and opens it to install. Updates come from this repository's **Releases** — that is the only place the app looks.

## Languages

The app language can be set to any of 11 languages. English and Bengali are fully translated today; the other nine currently show the English interface while their translations are completed.

|  |  |  |
|---|---|---|
| English | Bengali | Hindi |
| Marathi | Telugu | Tamil |
| Gujarati | Urdu | Kannada |
| Odia | Malayalam | |

Change it in **Settings → Language**. Provider languages and subtitle languages are set separately.

## Built on CloudStream

Zayn Play is built on [CloudStream](https://github.com/recloudstream/cloudstream)'s engine — providers, extensions, downloads — with its own Zayn Play design on top. CloudStream is open source under the GPL-3.0, and so is Zayn Play.

- **Package:** `app.netlify.zaynplay`
- **Design by:** Samim Mandal
- **Website:** https://zaynplay.netlify.app

## Contributing & issues

Found a bug, or want a feature? Open an [issue](https://github.com/TheSMandal/zayn-play/issues) with what happened, what you expected, and your app version (Settings → About). Pull requests are welcome.

## License

Zayn Play is free and open-source software, licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for the full text. You are free to use, study, change and share it, under the terms of the GPL-3.0.
