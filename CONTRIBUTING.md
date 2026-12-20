# Contributing

Thanks for helping. Small, focused changes are the easiest to review.

## Before you start

Open an issue for anything bigger than a small fix, so we can agree on it first. The app has a short list of promises (see [README.md](README.md) and [PRIVACY.md](PRIVACY.md)): no account, ads or analytics, and no connection unless the person taps something. A change that weakens a promise will not be merged.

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

## Pull requests

Keep one concern per pull request, explain what changed and why, and say how you checked it. By contributing, you agree that your work is licensed under the Apache License 2.0.
