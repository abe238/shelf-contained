# Changes

## 1.6.0

- Read aloud goes on with the screen off, and while you use another app. Press the power button and keep listening. This works with the voice of your device.
- **Stop** is on the lock screen and in the notification, and the pause button of headphones now stops the voice too, also with the screen on. The next **Play**, in the app, goes on at the same moment.
- The lock screen shows "Reading aloud" and never the title of the book.
- The Google Cloud voice still stops when you leave the app, because no text of a book goes to Google behind your back.
- With a sleep timer the screen may go dark by itself after ten minutes, and the voice goes on until the timer ends it.

## 1.5.0

- Sleep timer for read aloud: it stops after 15, 30 or 60 minutes, or at the end of the chapter. Tap the middle of the page while it reads, and choose under **Stop reading aloud after**. The line at the top shows how long is left. Then the screen may go dark, and the next **Play** goes on at the same moment.
- The sentence that is being read is marked on the page, and the mark moves along with the voice. Readers asked for this, one of them because of ADHD.
- The volume buttons can turn pages: down for the next page, up for the one before. This is off until you turn it on in the reading settings. While a voice reads, and for two seconds after it, they still change the volume.
- The very first **Play** with a voice starts sooner. Version 1.4.0 waited for a whole sentence there. On our Android 6 tablet, with the speech app not running yet, the first sound comes after 5.3 seconds instead of 8.3.
- **Stop** is silent at once, also when the speech engine is busy.

## 1.4.0

- Read aloud picks up where you stopped, in the middle of the sentence. Close the book, restart the tablet, come back tomorrow: **Play** goes on at that moment, about a third of a second earlier so you do not land in half a word. Before, that only worked roughly and while the book stayed open, and otherwise it began at the top of the page. A reader asked for this.
- Every book keeps its own moment. This works in EPUB files and in Kindle files (MOBI, PRC, AZW, AZW3), wherever they came from, and with every voice. PDF files cannot be read aloud.
- If the voice, its speed or its pitch changed in between, **Play** begins that sentence again from its first word. That also happens when the speech engine got an update.
- Turn a page yourself, or jump somewhere else, and **Play** starts at the page you chose.
- If the tablet dies while it reads, **Play** may go back a few seconds.
- For this, the app now plays the voice of your device from small sound files that it makes ahead. They stay on your device, no more than the last four, and are not in a backup.
- The moment is part of your backup.

## 1.3.0

- Reads PDF files without a password. Each page is shown the way it was made, and it fits the screen when you open it.
- Zoom with two fingers or with the slider in the reading settings. The zoom stays when you turn the page. A double tap in the middle shows the whole page again.
- Night colors, bookmarks, favorites, progress and your place work as in any book. Search, highlights, typefaces, links and read aloud do not work in a PDF.
- A page that is damaged or takes too long says so, and you can turn past it.
- The pages are drawn in a separate process that has no access to your files or the network.
- Book servers, the Project Gutenberg search and shared links still bring no PDF files.
- A very heavy or broken PDF can take a little over a minute to check when you add it, and books you add after it wait for that.
- The app keeps your place in up to 5,000 books. When that is full, it now asks before it forgets the place in the oldest one.

## 1.2.1

- Turning a page and opening the controls in a book with very long chapters is fast again on old devices. Only the pages near the one you read are drawn.
- While a book reads aloud, a line at the top says so. Tap it to stop.
- Play stays in the same place when the Voices button appears.
- The page turns in the middle of a sentence that runs over to the next page. The moment is an estimate from the speed of the voice.
- The Voices card says when a voice works already, and how to get back from the voice settings of Android. On Android 9 and older it has no Choose voice button once a voice works, and says where to change the voice.

## 1.2.0

- Reads a book aloud with the voice of your device, and turns the pages along. Only voices that the speech engine says work offline are used.
- A card for voices, with a tip for a better free and offline voice on Android 10 and newer.
- A Google Cloud voice with your own key, off until you turn it on. The text of the book goes to Google while it reads, and past the free amount Google charges you. The app counts the characters on this device and stops at a monthly limit.
- A guide for all three: [docs/read-aloud.md](docs/read-aloud.md).
- Adds very large MOBI and AZW3 books faster on old devices. On an Android 6 tablet the complete works of Shakespeare took 60 seconds as a MOBI file, and now take 19. The text, reading places, bookmarks and highlights stay the same.
- New switch in the reading settings, "Keep the screen on". Off, the screen goes dark after ten minutes without a touch, as before. On, it stays lit for as long as a book is open. It is saved with your backup.
- When a book that came from a shared link is cut off, the message now has a Try again button.

## 1.1.0

- Reads MOBI, PRC, AZW and AZW3 books without copy protection. The app turns each one into an EPUB on your device, once, when you add it.
- Says clearly when a Kindle-type book is copy-protected. Such a book still cannot be opened. KFX books cannot be opened either.
- Book servers and the Project Gutenberg search still offer EPUB files only.
- Fonts inside a Kindle-type book are left out, and a vector drawing shows as the word [Drawing].

## 1.0.0

The first release.

- Reads EPUB books without copy protection on Android 6.0 and newer.
- Adds books from the device, from your own book server (OPDS), from Project Gutenberg, and from a link that you share.
- Shows on each cover whether a book is here, on its way, or can be downloaded.
- Three typefaces, text size, day, night and automatic colors, brightness and warmth.
- Bookmarks, highlights, contents, and search in a book or in the whole library.
- Favorites, kept also when the book is not on the device.
- Saves and restores a backup of your reading places, bookmarks, highlights, favorites and settings.
- Works with screen readers, on small phones and large tablets.
- Connects only when you tap something that needs it. No app account, ads or analytics.
