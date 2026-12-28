# Privacy

Shelf Contained has no app account, no ads and no analytics. The app keeps your library and reading activity on your device. Apart from a backup that you save yourself, which holds your highlights, the text of a book leaves the app only when you tap **Play**. It then goes to the speech engine of your device, which is another app, or to Google if you turned on the Google Cloud voice. See [Reading aloud](#reading-aloud).

This page says exactly when the app connects, to whom, and what it sends.

## When it connects

Only after you tap something that needs a connection:

- Adding a book server (the app checks that the address answers with a catalog).
- Browsing or searching a book server, and tapping **Show more**.
- Searching Project Gutenberg, opening a result, and downloading a book.
- Sharing the link of a book to the app, or opening one with it. It always asks first.
- Tapping **Play** in a book, but only if you turned on the Google Cloud voice and gave it your own key. See [Reading aloud](#reading-aloud).

It never connects on its own. There is no check at startup, no background refresh, no update check, no crash report and no tracking. Book covers from remote catalogs are not loaded. Books themselves cannot load or send anything.

A connection is refused while a book is open (except for the Google Cloud voice, if you turned it on, and only between Play and stop), and while the **Offline** button is on. Turning Offline on or opening a book cuts a connection that is already running, and a late answer is thrown away. (What the Google Cloud voice does when you stop is under [Reading aloud](#reading-aloud).) A connection that was just being set up can still finish that step before it is closed, but no request is sent on it. A book whose download has completed, and whose length has been checked where the server gives one, is still added.

## Who it connects to

- The book server address you typed. Redirects are followed only when they stay on the same host, scheme and port. Your login is never sent anywhere else.
- Project Gutenberg, at https://www.gutenberg.org (or gutenberg.org), for the Free books search and downloads.
- The server of a book link that you share with the app. A download link often leads to another server, so the app follows it there, only over `https://` and never with a login. The question before the download says so and names the first server. The address of the link is not kept.
- Google Cloud Text-to-Speech, at https://texttospeech.googleapis.com, only if you turned on the Google Cloud voice. Redirects are not followed.

That is the complete list. The text links on the Free books tab (Project Gutenberg, Standard Ebooks, Internet Archive, ManyBooks, Libby) and the Gutenberg terms link open your web browser. So does the F-Droid button on the Voices card, which opens the page of a voice app on f-droid.org. After that, your browser's own rules apply. The app sends nothing to those sites itself.

## What a server can see

- Your IP address, as with any connection.
- What you ask for: the words you search for and the book you pick.
- A User-Agent that names the app and its version: `ShelfContained/<version> (+https://github.com/abe238/shelf-contained)`.

The app sends no cookies and no Referer, and it keeps no web cache. The released app writes nothing about titles, addresses or logins to the system log. A debug build that you make yourself can log a file name.

## Reading aloud

Only after you tap Play in a book.

**The voice of your device.** This is the normal one. The app hands the text of the book, a sentence at a time, to the speech engine that is installed on your device, such as the one from Google or Samsung. The engine writes the sound into small files in the private storage of the app, which other apps cannot read. The last four stay there until the next reading replaces them or you remove a book, so **Play** can go on in the middle of a sentence. They are never in a backup. The app itself connects to nothing for this. It uses only voices that the engine says work without a connection, checks that again before every piece, and tells you when a language has only online voices, because those would send the text to a server. The engine is another app with its own rules, so Shelf Contained cannot check or control what it does with the text. With this voice, reading goes on when the screen is off or you use another app. While it does, Android shows a notification with **Stop**. It says "Reading aloud" and not which book, because others can see a lock screen. Reading stops when you tap **Stop**, close the book, swipe the app away, unplug headphones, or another app takes the sound.

**The Google Cloud voice.** Off until you turn it on, accept a warning, and give the app your own Google key. Then, while it reads:

- The text of the book goes to Google, a short piece at a time, up to two pieces ahead of what you hear. With it go the language, the name of the voice, your key, and the package name and certificate fingerprint of the app, so that you can limit the key to this app. Google sees your IP address.
- It stops when the screen goes off or another app takes the screen.
- It sends text only between Play and stop. Stopping, closing the book or leaving the app drops every piece that was not sent yet. A piece that was already sent may still finish, for about 20 seconds at most, and its sound is saved, because it may be paid for. **Offline**, turning the voice off, changing or removing the key, and deleting the clips or the book cut the connection at once, and the sound of a piece that was already sent is then lost. Text that has already left cannot be called back.
- The app does not send the title, the author, your library or your reading place as such. The text can still give the book away.
- It uses your own Google account and billing. Google's terms apply. Past the free amount, Google charges you. The app counts the characters it sends each month, and stops at a limit that you can lower. It counts this device only. Other devices and apps on the same Google account are not in the count.
- You type the key into a window of Android, so it never passes through the page that shows the book. It is encrypted with a key that stays in the Android Keystore. The app never shows it again, writes it to no log, and puts it in no backup. **Remove key** deletes it from the device, but does not cancel it at Google.
- The sound is kept on the device, up to 500 MB, so that nothing is paid for twice while it is there. A piece whose sound never arrived is sent again when you play it again. **Delete all clips** removes it, and the sound of a book goes when you remove the book.

How to set it up, limit it and turn it off: [docs/read-aloud.md](docs/read-aloud.md).

## Logins

A login is accepted only for `https://` book servers. It is stored on the device, encrypted with a key that stays in the Android Keystore, and it is sent only to that server. A home server (`http://` with a private number) never stores or sends a login. If it asks for one, the app tells you and stops.

## Plain http and Android's permission

Home servers use `http://`, which is not encrypted. Others on your Wi-Fi could see which books you download, so the question before the first connection says so, and the server row says "Not encrypted" from then on.

Android has no setting that means "plain http for private home numbers only". The app's manifest sets `usesCleartextTraffic` to true, which is broader: it lets any code in the app open a plain http connection to any address. The narrower rule is in the app's own code (`net/Address.java` decides what is allowed, and `net/Fetcher.java` is the only class that opens connections). The app's code allows `http://` only for the private ranges 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16. Web addresses must use `https://`. Only the code enforces this rule.

Secure connections check certificates against the system's trusted roots first, then against a few public roots bundled with the app for older Android versions. Android 7 and newer do not trust certificates that a user installed. Android 6 does, so there, a certificate that somebody installed on the device can let them read what the app sends and receives, including a Google key.

## What stays on the device

Everything else. Apart from what this page names above, it never leaves:

- Your books and their covers.
- Your library list (for a book from a book server or Project Gutenberg, with a note of where it came from), reading places, bookmarks, highlights, favorites and text settings.
- Your saved book servers.
- Your Google key, the count of characters, and the sound of what was read, if you use the Google Cloud voice.

A backup is made only when you tap **Save a backup**, and it goes to the place that you pick. It holds reading places, bookmarks, highlights with their text, favorites, settings, and the titles and authors of the books on the shelf. It holds no book files, book servers, logins, Google key or addresses. It is not encrypted. If you pick a cloud folder, that service gets the file.

The app needs internet access. It also has the right to stay awake and show a notification while a voice reads, and uses it for nothing else. On Android 9 and older it can also ask for permission to read storage, and only when another app hands it a book by file path. Newer versions of Android never ask. Android backup is turned off, so none of this goes to a cloud backup. The web view inside the app has its own network loading blocked, and Google's metrics and Safe Browsing checks for it are turned off. Removing the app removes its data.
