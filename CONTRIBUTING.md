# Contributing

Thanks for helping. Small, focused changes are the easiest to review.

## Before you start

Open an issue for anything bigger than a small fix, so we can agree on it first. The app has a short list of rules (see [README.md](README.md) and [PRIVACY.md](PRIVACY.md)): no account, ads or analytics, and no connection unless the person taps something. A change that breaks one of them will not be merged.

## Rules for the code

- Java only, with no runtime dependencies. The build stops if one gets into the release. Test dependencies are JUnit 4 and org.json.
- Network code lives in the `net` package. Only `net/Fetcher.java` opens connections.
- JavaScript and CSS use the syntax of Chrome 60, because old tablets ship an old WebView: `var` and plain functions, no `async` functions, no grid, no flex `gap`.
- Plain US English in code comments and docs. Short sentences.
- No keys, passwords, real addresses or captured feeds in the repository. Test fixtures use invented books, `example.com` and addresses like `192.0.2.x`.

## Tests

```
tools/check.sh
```

A test must not make a sound, use the internet or write outside a temp folder. New logic with a branch, a loop or a parser needs a test next to the others.

## Speed

A release must be as fast as the one before, or faster, and use no more memory. There is no allowance. `tools/speed/speed.mjs` runs both versions by turns on a real device, ten rounds each (the gate wants at least five), and writes every number to `tools/speed/result.txt`. `tools/speed/gate.sh` stops the release when the average is worse than the noise of the device explains, when the run is too noisy to tell, or when the code has changed since.

Build both as debug copies with a name of their own, so the app on the device and its books are not touched. The old version gets the name `.base`, the new one `.bench`:

```
./gradlew -I tools/speed/copy.gradle -Psuffix=.bench assembleDebug
```

Install both, allow them to read files, and run `node tools/speed/speed.mjs SERIAL OLD_VERSION`. It takes about ten minutes. Then make both copies again with `-Psound=yes` and the suffixes `.oldplay` and `.newplay`, set the media volume of the device to 0, and run `node tools/speed/first.mjs SERIAL OLD_VERSION`. It measures how long the very first **Play** takes until there is sound, and adds that to the same file. One run can mislead, so repeat a bad one with the same two builds before you change code.

## Pull requests

Keep one concern per pull request, explain what changed and why, and say how you checked it. By contributing, you agree that your work is licensed under the Apache License 2.0.
