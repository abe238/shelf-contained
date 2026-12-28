<p align="center"><img src="docs/media/hero.png" alt="Shelf Contained: a digital fast, with books. Three tablets: a free book search, the library, and reading at night." width="100%"></p>

<p align="center"><b>A free, open-source e-reader for the Android gathering dust in your drawer.</b><br>
Load it with books. Tap <b>Offline</b>. Go read somewhere without a feed.</p>

<p align="center">
<a href="https://github.com/abe238/shelf-contained/releases/latest/download/shelf-contained.apk"><img alt="Get the app" src="https://img.shields.io/badge/%E2%AC%87%20Get%20the%20app-0.5%20MB%20APK-0f6b62?style=for-the-badge"></a>
<a href="#install"><img alt="Add to Obtainium" src="https://img.shields.io/badge/Obtainium-auto%20updates-d9ac78?style=for-the-badge"></a>
<a href="https://shelf-contained.abediaz.ai"><img alt="Website" src="https://img.shields.io/badge/see%20it-website-1d2322?style=for-the-badge"></a>
<a href="https://github.com/abe238/shelf-contained/stargazers"><img alt="Star on GitHub" src="https://img.shields.io/github/stars/abe238/shelf-contained?style=for-the-badge&label=%E2%AD%90%20star&color=566361"></a>
</p>

<p align="center">
<img alt="Android 6.0+" src="https://img.shields.io/badge/Android-6.0%2B-0f6b62">
<img alt="EPUB, MOBI and PDF" src="https://img.shields.io/badge/reads-EPUB%20%C2%B7%20MOBI%20%C2%B7%20PDF-d9ac78">
<img alt="Reads aloud" src="https://img.shields.io/badge/reads%20aloud-offline-0f6b62">
<img alt="No account, ads or analytics" src="https://img.shields.io/badge/account%20%C2%B7%20ads%20%C2%B7%20analytics-none-1d2322">
<img alt="License Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-566361">
</p>

<p align="center"><img src="docs/media/tour.gif" alt="A tour: the shelf, free books from Project Gutenberg, a home book server, the Offline switch, and reading by day and night." width="720"></p>

## It started with a TV remote

I found an old TV remote in a box. Turned out it was a 6-inch Android tablet from 2016. The TV? Long gone.

Slow chip. 1.4 GB of memory. Stuck on Android 6. But it had a USB port, and that's all Claude Code needed. A few prompts later, it was my e-reader for years of EPUBs.

Then I kept going. Free libraries. My home book server, with the whole collection a tap away. Libby next door for library-card loans.

**Big company product vibe, cheapest budget on Earth.** The code is open. Own it. Break it. Make it weirder.

> **Got a tablet in a drawer? [Star the repo](https://github.com/abe238/shelf-contained/stargazers). ⭐** One second for you, and the next person with a dusty tablet finds this.

## How it works

| 1. Find the old tablet | 2. Add books | 3. Read offline |
| --- | --- | --- |
| Any Android 6+ tablet or phone. Install the app. It's 0.5 MB, smaller than most selfies. | Your EPUB, MOBI and PDF files, 75,000 free classics from Project Gutenberg, or your own book server. | Tap **Offline**. Everything's already on the tablet. Go. |

## Take a digital fast

**Grab your books. Go offline. Just read.**

On a cruise, a long flight, a cabin weekend or a quiet Sunday. No pings, no feeds, no inbox. Only the page.

No account. No ads. No feed trying to eat your evening.

## The $20 e-reader

The tablet is the remote of a Vizio TV, model XR6M10. **Want one?** [Search eBay for XR6M10](https://www.ebay.com/sch/i.html?_nkw=vizio+xr6m10). On December 19, 2026, working ones started at about $20 plus shipping, or $28 delivered. Check thrift stores and [ShopGoodwill](https://shopgoodwill.com) too. Any Android 6+ tablet or phone gathering dust works just as well.

Literacy matters. Go build one. Have fun reading.

## What it does

| | |
| --- | --- |
| <img src="docs/screenshots/02-library.png" alt="The library" width="240"> | **Your shelf.** Covers, search, favorites and sorting. Open the book you were reading in one tap. |
| <img src="docs/screenshots/34-free-books-icons.png" alt="Free books" width="240"> | **Free books, built in.** Search 75,000+ Project Gutenberg classics inside the app. Links to Standard Ebooks, Internet Archive, ManyBooks and Libby. |
| <img src="docs/screenshots/23-books-on-a-server.png" alt="A home book server" width="240"> | **Your own book server.** Connect Calibre-Web or any OPDS catalog on your NAS at home, or on the web over https. Tap the arrow on a cover to download. |
| <img src="docs/screenshots/09-reading.png" alt="Reading" width="240"> | **A page that feels like a page.** Typefaces, sizes, highlights, bookmarks and in-book search. |
| <img src="docs/screenshots/12-reader-settings-night.png" alt="Night reading" width="240"> | **Night and warmth.** Dim the page and warm the colors to read late without waking the room. One switch keeps the screen on for as long as the book is open. |
| <img src="docs/screenshots/27-offline-on.png" alt="Offline" width="240"> | **One switch for offline.** The Offline button stops every connection. |

Every screen is in [docs/screenshots](docs/screenshots).

## What it does not do

Four gaps on the shelf, left on purpose.

- **Locked books.** It opens EPUB, MOBI and PDF (DRM-free) only.
- **Library loans.** Copy-protected loans open only in the library's own app. Libby is one tap away.
- **Sync.** Nothing moves between devices unless you move a backup file.
- **App stores.** You install it from GitHub.

## Install

Shelf Contained isn't in an app store. Pick your favorite way in.

1. **Download the app.** On your tablet or phone, open [the latest release](https://github.com/abe238/shelf-contained/releases/latest) and tap `shelf-contained.apk`. Open the file. If Android asks, allow installs from your browser, then tap **Install**.
2. **Get updates with [Obtainium](https://obtainium.imranr.dev).** Install Obtainium, then on your device open `obtainium://add/https://github.com/abe238/shelf-contained` (or add this repository's address in Obtainium by hand). Obtainium tells you when a new version is out. It needs Android 8 or newer. On Android 6 or 7, download the new file and install it over the old one.
3. **Build it yourself**, below.

[docs/INSTALL.md](docs/INSTALL.md) has every step, updates, and how to check the file.

## Build it yourself (no coding needed)

1. Install [Android Studio](https://developer.android.com/studio). It's free and brings everything else you need.
2. On its welcome screen, choose **Get from Version Control**. Paste `https://github.com/abe238/shelf-contained` and press **Clone**. Wait while it downloads.
3. On your tablet, turn on USB debugging (Settings → About → tap **Build number** seven times, then Developer options → **USB debugging**). Plug it in.
4. Press the green **Run** ▶ button. The app installs and opens on your tablet.

Comfortable in a terminal? See [Build from the command line](#build).

## What it reads

**EPUB, MOBI and PDF (DRM-free).**

| Format | Works |
| --- | --- |
| EPUB without copy protection | Yes |
| MOBI, PRC, AZW and AZW3 without copy protection | Yes, from version 1.1 |
| PDF without a password | Yes, from version 1.3, as pages |
| Any book with copy protection (DRM) | No |
| KFX and other formats | No |

A Kindle-type book is turned into an EPUB once, on your device, when you add it. Fonts inside it are left out. Keep the original file if you want it: the app keeps only the converted book.

A PDF is a stack of fixed pages, so the app shows each page the way it was made. Zoom with two fingers or with the slider in the reading settings. Night colors, bookmarks and your place work. Search, highlights, typefaces, links and read aloud do not. A very heavy or broken PDF can take a little over a minute to check when you add it, and books you add after it wait for that.

Prefer a button to a tap? Turn on **Volume buttons turn pages** in the reading settings. While a voice reads, they still change the volume.

Long chapters turn fast on old tablets too, from version 1.2.1. In a chapter of 176 pages, a swipe on our Android 6 tablet took about two seconds before, and takes a quarter of a second now.

We time it, because "feels fast" is not a number. Version 1.5.0 on that same old tablet, in a book with one very long chapter (average of 10 rounds, by turns with 1.4.0, which was no faster):

| | |
| --- | --- |
| Next page, from the button to the drawn page | 90 ms |
| Opening the long chapter | 1.50 seconds |
| Memory, as Android counts it (1.4.0 on the same day: the same) | about 74,000 KB |
| The very first **Play**, with the speech app not running yet, until the first sound (6 rounds) | 5.3 seconds, was 8.3 in 1.4.0 |

A new version that does worse on any of the three does not ship. [How we measure](CONTRIBUTING.md#speed).

## Adding a book

- On the **On this device** tab, tap **Add a book** (**Add books** while the shelf is empty) and pick one or more EPUB, MOBI or PDF files.
- Use **Share** from another app, or **Open with** from a file manager.
- Share the link of an EPUB or MOBI file from your browser: hold the link, tap **Share link**, and pick Shelf Contained. The app asks, downloads the book and opens it. This also helps on old Android versions, where the browser refuses many sites because it does not know their certificates.
- A book you already have is not added twice. It moves to the front when the shelf is sorted by **Recent**.
- If the shelf is empty, **Try a sample book** adds a short EPUB that comes with the app.

## Book servers

Keep the whole collection on a computer or NAS at home, and load only what fits. Open **Book servers**, tap **Add a book server**, and type its address, for example `http://192.168.1.20:8083/opds`. It works with Calibre-Web and other servers that speak OPDS 1.2. From a server, the app downloads EPUB files only.

Which addresses work, and how logins are kept: [docs/BOOK-SERVERS.md](docs/BOOK-SERVERS.md).

## Free books

The **Free books** tab searches [Project Gutenberg](https://www.gutenberg.org/) from inside the app and downloads EPUB files from gutenberg.org. Below the search box are plain text links that open your browser: Project Gutenberg, Standard Ebooks, Internet Archive, ManyBooks and Libby (**Open Libby**).

On a book's page on one of those sites, tap EPUB or EPUB3. Then open the download with Shelf Contained.

## Read aloud

Eyes tired? Tap **Play** in a book and the tablet reads it to you, turning the pages as it goes. A line at the top says that it is reading. Tap that line to stop.

Stop in the middle of a sentence and come back tomorrow: **Play** picks up where you stopped, even if you closed the book or restarted the tablet. Every book keeps its own moment. Turn the page yourself, and it starts from the page you chose.

The sentence you hear is marked on the page. Turn the screen off and it keeps reading. **Stop** is on the lock screen. Reading yourself to sleep? Set the sleep timer: 15, 30 or 60 minutes, or the end of the chapter.

- **Out of the box:** the voice that is already on your device. Free, offline, occasionally a robot.
- **Less robot:** on Android 10 or newer, add [SherpaTTS](https://f-droid.org/packages/org.woheller69.ttsengine/) from F-Droid. Also free, also offline.
- **Fancy:** a Google Cloud voice with your own key. Off until you turn it on. The text of the book goes to Google while it reads, and past the free amount Google charges you. This one stops when the screen goes off.

Every step, the free amounts and the off switch: [docs/read-aloud.md](docs/read-aloud.md).

## Backup

Tap the **i** at the top of the library. **Save a backup** writes one file with your reading places, bookmarks, highlights, favorites and settings. **Restore a backup** adds what is in the file to what is on the device, and removes nothing. A place comes back when the same book file is on the shelf. The file does not hold books, book servers, logins or a Google key, and it is not encrypted.

## Offline

The **Offline** button at the top turns every connection off. The app also connects only when you tap something that needs it. See [PRIVACY.md](PRIVACY.md) for exactly when and to whom.

## Requirements

- Android 6.0 (API 23) or newer.
- Android System WebView version 60 or newer. If it is older, the app shows a plain screen that says so and asks you to update WebView in the Play Store.

Version 1.6.0 was tested on one Android 6 tablet and on emulators with Android 10 and 16. No real phone has run it yet. Read aloud ran on the tablet with its Google voice, with the sound turned off, and the Google Cloud voice has never run with a real key.

## Build

You need JDK 21 and the Android SDK (platform 36 and Build Tools 36.0.0). Set `ANDROID_HOME` or put the SDK path in `local.properties` (`sdk.dir=...`).

```
git clone https://github.com/abe238/shelf-contained.git
cd shelf-contained
./gradlew installDebug
```

That builds the app and installs it on the connected device. [docs/INSTALL.md](docs/INSTALL.md) has the steps for macOS, Linux, Windows and Android Studio.

One command runs every check:

```
tools/check.sh
```

It needs Node 22, Python 3 and Google Chrome, which opens the page without a window. Set `CHROME` if yours is in an unusual place.

A release build needs a signing key that is not in this repository. Set `SHELF_KEYSTORE`, `SHELF_KEYSTORE_PASSWORD`, `SHELF_KEY_ALIAS` and `SHELF_KEY_PASSWORD` in `~/.gradle/gradle.properties` or the environment. Without them, `assembleRelease` fails on purpose.

`tools/release.sh` makes the files of a release. It stops when this page, the guides or the website do not mention the new version and what it can do. `tools/fresh.py` has that check, and `tools/facts.txt` has the list. It also stops when the new version turns pages slower, opens a long chapter slower or uses more memory than the last one, measured on a real tablet: see [CONTRIBUTING.md](CONTRIBUTING.md#speed).

Generated files and how to rebuild them:

| File | Command |
| --- | --- |
| `app/src/main/assets/lib/hyphen.js` | `node tools/hyphen.mjs` |
| `app/src/main/assets/sample.epub` | `tools/sample.sh` |
| `app/src/main/assets/licenses.txt` | `tools/licenses.sh` |

How the app is made, and why, is in [docs/CONTEXT.html](docs/CONTEXT.html). To help, see [CONTRIBUTING.md](CONTRIBUTING.md). To report a security problem, see [SECURITY.md](SECURITY.md).

## License

Apache License 2.0, provided as is, with no warranty. A hobby project: no promises on security or support. See [LICENSE](LICENSE), [NOTICE](NOTICE) and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
