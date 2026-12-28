# Read aloud

Your hands are in the dishes. The book isn't finished. Let the tablet read.

There are three voices. Start at the top and stop when you like what you hear.

| Voice | Cost | Needs internet | In a word |
| --- | --- | --- | --- |
| [The one already on your device](#1-the-voice-you-already-have) | Free | No | Already there, sometimes a robot |
| [SherpaTTS](#2-a-better-voice-free-and-offline) | Free | Once, to fetch a voice | Less robot |
| [Google Cloud, with your own key](#3-the-google-cloud-voice-with-your-own-key) | Free up to a point, then Google charges you | Yes | Less robot, more homework |

Prices, menus and versions on this page come from the official pages linked here, checked on December 20, 2026. We read those pages. We did not click through Google's console with a real account, so a button may have moved.

## 1. The voice you already have

1. Open a book and tap **Play** (▶).
2. The first sentence can take a while on an old tablet. "Getting the voice ready…" means it is working on it.
3. A line at the top of the page says **Reading aloud**. Tap it to stop, or tap the button again.

**Come back whenever you like.** The next **Play** picks up where you stopped, in the middle of the sentence, about a third of a second earlier so you do not land in half a word. That also works tomorrow, after you closed the book or restarted the tablet, and every book keeps its own moment. A few things to know:

- If you turn a page yourself or jump somewhere else, **Play** starts at the page you chose.
- If you change the voice, its speed or its pitch, or the speech engine gets an update, the sentence begins again from its first word (a very long sentence is read in parts, and then the part does).
- If the battery dies in the middle of a sentence, or you swipe the app away while it reads, you may hear the last few seconds again.
- Take a book off the shelf and add the same file again, and it still knows. Another edition is another book.
- PDF files cannot be read aloud, and books with copy protection do not open here at all.

**Follow along.** The sentence that you hear is marked on the page, and the mark moves with the voice. The app does not know the single words, only the sentences.

**Screen off? Fine.** Press the power button and keep listening. You can also use another app meanwhile. To stop, use **Stop** on the lock screen or in the notification (newer Android shows **Pause** there, which does the same), or the pause button of your headphones. To go on, open the app and tap **Play**: it starts at that moment. The lock screen says "Reading aloud" and not which book. The Google Cloud voice is the exception: it stops when the screen goes off or you leave the app. The voice of the device can end there too, in the rare case that it takes very long over a sentence or cannot make a sound file of it. **Play** goes on from that sentence.

**Falling asleep?** Tap the middle of the page. Under **Stop reading aloud after**, choose 15, 30 or 60 minutes, or **Chapter** for the end of the chapter. The line at the top shows how long is left. When the time is up, the voice stops, even in the middle of a sentence. With a timer, the screen may go dark ten minutes after your last touch, and the voice reads on until its time is up. The next **Play** goes on at that moment. If you stop earlier, the timer stays set, and the next **Play** starts the full time again. After it has stopped the reading once, it is off. If you chose **Keep the screen on**, the screen stays on. Some books put several chapters into one file, or one chapter into several. Then "the end of the chapter" is the end of that file.

The pages turn by themselves, also in the middle of a sentence. That moment is an estimate, so it can be a little early or late. Turn one yourself and the reading stops, because you clearly have other plans. It also stops when you close the book, swipe the app away, unplug your headphones, or another app wants the sound. The volume buttons change the volume while it reads, also if you made them [turn pages](../README.md#what-it-reads).

The app uses only voices that the speech engine says work without a connection, so this is fine with **Offline** on. The engine is another app, and Shelf Contained cannot control what it does.

**No voice, or the wrong language?** On most devices, open **Settings**, **Accessibility**, **Text-to-speech output**. Pick the engine and the language there, and use **Install voice data** for another language. Names differ a little per device. ([Google's help page](https://support.google.com/accessibility/android/answer/6006983))

## 2. A better voice, free and offline

The **Voices** card is behind the speaker button at the top of a book. The button appears after your first **Play**. Tap the middle of the page to see the bars again. On Android 10 or newer, the card has this tip:

> Robot voice? Get a better one, free and offline: 1. Install SherpaTTS from F-Droid. 2. Open it once so it can grab a voice. 3. Tap Choose voice below, then pick SherpaTTS.

The same thing, slower:

1. Tap **F-Droid** on the card. It opens [the SherpaTTS page](https://f-droid.org/packages/org.woheller69.ttsengine/) in your browser. F-Droid is a store for free, open-source apps. It recommends that you [install its own app first](https://f-droid.org/en/docs/Get_F-Droid/), so that you hear about updates. **Download APK** on the page works too.
2. Install SherpaTTS and open it. Pick a voice from the list in your book's language. It downloads once, so do this on Wi-Fi. It keeps one voice per language.
3. Back in the book, tap **Choose voice** on the card and pick **SherpaTTS**.
4. Tap **Play**.

What you are installing:

| | |
| --- | --- |
| Android | 10 or newer. On 6 to 9, stay with voice 1 or try voice 3. |
| Size | 86 MiB for the app (version 3.4), plus the voice. Two English examples: [63 MB](https://huggingface.co/csukuangfj/vits-piper-en_US-lessac-medium) and [121 MB](https://huggingface.co/csukuangfj/vits-piper-en_US-ryan-high). |
| Languages | 48 in version 3.4, from Arabic to Welsh ([the list](https://github.com/woheller69/ttsengine/blob/36de213ea3695cba683241076b83fa23a54d5f90/app/src/main/res/values/arrays.xml)) |
| License | GPL-3.0, [source on GitHub](https://github.com/woheller69/ttsengine) |
| Internet | Only to download voices, from Hugging Face. F-Droid flags that as a non-free network service. |

SherpaTTS is somebody else's app, with its own rules. And one cloud on the horizon: [its developer says](https://github.com/woheller69/ttsengine#readme) it will stop working on certified Android devices when Google starts to require developers to identify themselves. Google plans that [worldwide for 2027](https://developer.android.com/developer-verification).

## 3. The Google Cloud voice, with your own key

This one is off until you turn it on. Read this box first.

> **The deal.** While it reads, the text of your book goes to Google. It uses your own Google account and your own billing. Past the free amount, Google charges you. We never see your key, your book or your money.

Still here? You do this once, and a computer makes it easier.

### What is free

The app uses Google's WaveNet voices, and no others.

| | Characters a month |
| --- | --- |
| Free from Google | 4,000,000, then $4 for each million |
| The app stops at | 3,500,000. You can lower that. You can raise it to 3,900,000 and no further. |

([Google's prices](https://cloud.google.com/text-to-speech/pricing), in US dollars.) Spaces and line breaks count. For scale, *Pride and Prejudice* is about 730,000 characters, so the limit leaves room for about four of those a month.

The app counts before it sends, and a request that fails counts too. There is also a brake: 120,000 characters in an hour, in case something goes round in circles. At the limit or the brake, the voice of your device goes on.

**The app counts this device only.** A second tablet, or another app on the same Google account, is not in the count. Two tablets can pass the free amount together while each one thinks it is being good. The count also believes the clock of the device: if you set the clock to a later month, it starts again at zero, and Google's does not.

Replays cost nothing while the app still has the sound. It keeps up to 500 MB and drops the oldest book first. Hearing a deleted page again costs again. So does a piece whose sound got lost on the way to you.

### Step 1: Make a project

1. Sign in to the [Google Cloud console](https://console.cloud.google.com/).
2. Open [Manage resources](https://console.cloud.google.com/cloud-resource-manager) and click **Create project**.
3. Name it something you will recognize in a year, such as `book-voice`. Click **Create**.

A project of its own keeps this apart from anything else you do there. ([Google's steps](https://docs.cloud.google.com/resource-manager/docs/creating-managing-projects))

### Step 2: Turn on billing

Google asks you to link a billing account to a new project. Text-to-Speech needs one, even if you stay inside the free amount. Yes, this is the scary step. Step 5 is there for that. ([Google's steps](https://docs.cloud.google.com/text-to-speech/docs/get-started))

### Step 3: Turn on Text-to-Speech

1. Check that your project is the one selected at the top of the page.
2. In the search bar at the top, type `speech` and choose **Cloud Text-to-Speech API**.
3. Click **Enable**.

### Step 4: Make a key and put it on a short leash

A key is a long password that spends your money. So this one gets to do a single job, for a single app.

1. In a book, tap **Play** once, tap the middle of the page, and tap the speaker button at the top. On the **Voices** card, tap **Google Cloud voice**. It shows the fingerprint of the app (SHA-1) before you have a key. Keep it in view.
2. On the computer, open [Credentials](https://console.cloud.google.com/apis/credentials). Click **Create credentials**, then **API key**.
3. Under **API restrictions**, choose **Restrict key** if it asks, then **Cloud Text-to-Speech API** and nothing else. **This is the limit that really protects the key.** Whoever finds it can use this one service and no other.
4. Under **Application restrictions**, choose **Android apps**. Click **Add** and fill in:
   - Package name: `io.github.abe238.reader`
   - SHA-1 certificate fingerprint: the one on the card. **Copy SHA-1** copies it.
5. Click **Done**, then **Create**. Leave the service account box alone.
6. Copy the key. Do not email it, post it, or put it in a screenshot.

If you already made the key, click its name in the list, set both restrictions there, and click **Save**. ([Google's steps](https://docs.cloud.google.com/docs/authentication/api-keys))

The Android limit is a lock on a garden gate: Google itself says it is easy to get around. Set it anyway, and treat the key as a secret. The card shows the fingerprint of the app that you really have, so this also works for an app that you built yourself.

### Step 5: Set an alarm for money

1. Open [Billing](https://console.cloud.google.com/billing), then **Budgets & alerts**. Click **Create budget**.
2. Choose **Alerts only**, give it a name, and click **Next**.
3. Keep **Monthly**, pick your project, and click **Next**.
4. Choose **Specified amount** and type a small number, such as 1. Click **Next**.
5. Keep the alerts at 50%, 90% and 100%. Click **Finish**.

**An alert does not stop the charges.** It sends you an email, and the email can come late. Google also offers a **Spend cap enforcement** budget, but on the day we checked, Text-to-Speech was not on [the list of services it covers](https://docs.cloud.google.com/billing/docs/how-to/budgets-spend-caps). To stop for real, turn the voice off or [cut the key](#turn-it-off). ([Google's steps](https://docs.cloud.google.com/billing/docs/how-to/budgets))

### Step 6: Give the key to the app

1. On the **Voices** card, tap **Google Cloud voice**, then **Turn on**.
2. Read the warning. Tap **I agree** if you do.
3. Android opens a small window for the key. Paste it or type it there, and tap **Save**. The window hides the key, blocks screenshots, and keeps it away from the page that shows your book.
4. Keep the monthly limit, or lower it with **Change the limit**.
5. Tap **Play**. A small line shows how many characters you have used this month.

If the cloud voice cannot read, the app goes on with the voice of the device until the next **Play**, and tells you why. It does not repeat the same reason at every Play. No words are skipped. That happens with no internet, **Offline** on, a refused key, the limit or the brake reached, or a language that Google has no WaveNet voice for.

### What goes to Google

- The text, a short piece at a time, up to two pieces ahead of what you hear.
- The language and the name of the voice.
- Your key, and the package name and fingerprint of the app, so that the leash works.
- Your IP address, as with any connection.

It goes there only between **Play** and stop. When you stop, close the book or leave the app, every piece that was not sent yet is dropped. A piece that was already sent may still finish, for about 20 seconds at most, and its sound is saved, because you may have paid for it. **Offline**, turning the voice off, changing or removing the key, and deleting the clips or the book cut the connection at once, and then the sound of a piece that was already sent is lost. Text that has already left is already at Google, and may count as used.

On Android 6, a security certificate that somebody installed on the device can let them read this traffic, key included. Newer versions do not trust such certificates here. If the old tablet came from a workplace or a stranger, reset it first.

The app does not send the title, the author, your library or your place in the book as such. The text itself may well give the book away. [Google says](https://docs.cloud.google.com/text-to-speech/docs/data-logging) that it does not log the text or the audio of this service.

On your device, the key is stored encrypted. The app never shows it again and never puts it in a backup. More in [PRIVACY.md](../PRIVACY.md).

### Turn it off

- **For now:** on the **Voices** card, tap **Google Cloud voice**, then **Turn off**. Or tap **Offline**, which stops every connection.
- **On this device for good:** on the same card, tap **Remove key**. Tap **Delete all clips** if you want the space of the saved sound back.
- **At Google:** delete the key on the [Credentials](https://console.cloud.google.com/apis/credentials) page. Do this if the tablet is lost or the key got out. Removing the key from the app does not cancel it at Google.
- **Everything:** find **Cloud Text-to-Speech API** in the [API Library](https://console.cloud.google.com/apis/library) and click **Disable API**. Or [disable billing](https://docs.cloud.google.com/billing/docs/how-to/modify-project) for the project. What you used before that is still billed.
