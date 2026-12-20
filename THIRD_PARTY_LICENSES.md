# Third-party licenses

Shelf Contained itself is licensed under the Apache License 2.0 (see `LICENSE` and `NOTICE`).
The app ships with no runtime code libraries. It does ship the fonts, the hyphenation data and the public root certificates listed here.
The app shows these notices and the full license texts under **Free books**, **Licenses**. That file, `app/src/main/assets/licenses.txt`, is built by `tools/licenses.sh`.

## Fonts

All four typefaces are used under the SIL Open Font License, Version 1.1. The full license text for each is in the `licenses/` folder.
They are bundled as WOFF2 files in `app/src/main/assets/fonts/`.

| Typeface | Copyright | License text |
| --- | --- | --- |
| Figtree | Copyright 2022 The Figtree Project Authors (https://github.com/erikdkennedy/figtree) | `licenses/figtree-OFL.txt` |
| Literata | Copyright 2017 The Literata Project Authors (https://github.com/googlefonts/literata) | `licenses/literata-OFL.txt` |
| Newsreader | Copyright 2020 The Newsreader Project Authors (http://github.com/productiontype/Newsreader) | `licenses/newsreader-OFL.txt` |
| Vollkorn | Copyright 2018 The Vollkorn Project Authors (https://github.com/FAlthausen/Vollkorn-Typeface) | `licenses/vollkorn-OFL.txt` |

## Hyphenation patterns

`app/src/main/assets/lib/hyphen.js` is built by `tools/hyphen.mjs` from `tools/hyph-en-us.tex`, the unchanged US English pattern file published by the hyphenation project (https://github.com/hyphenation/tex-hyphen). The code in `hyphen.js` is our own implementation of Liang's algorithm. Only the pattern data comes from the file below.

The file holds the additional patterns of Gerard D.C. Kuiken and, as it says itself, the original patterns and exceptions from Donald E. Knuth's `hyphen.tex`. Its notice:

Copyright (C) 1990, 2004, 2005 Gerard D.C. Kuiken

Copying and distribution of this file, with or without modification, are permitted in any medium without royalty provided the copyright notice and this notice are preserved.

## Root certificates

`app/src/main/res/raw/*.pem` holds nine public root certificates, unchanged. They are used to check web servers on older Android versions. The app trusts the system's own certificates first. Their issuers publish them so that software can check certificates with them, and all nine are in Mozilla's list of trusted roots. The files carry no license text of their own.

| Certificate | Issuer, and where it is published | SHA-256 fingerprint |
| --- | --- | --- |
| ISRG Root X1 | Internet Security Research Group, https://letsencrypt.org/certificates/ | `96bcec06264976f37460779acf28c5a7cfe8a3c0aae11a8ffcee05c0bddf08c6` |
| ISRG Root X2 | Internet Security Research Group, https://letsencrypt.org/certificates/ | `69729b8e15a86efc177a57afb7171dfc64add28c2fca8cf1507e34453ccb1470` |
| SSL.com Root Certification Authority RSA | SSL Corporation, https://www.ssl.com/repository/ | `85666a562ee0be5ce925c1d8890a6f76a87ec16d4d7d5f29ea7419cf20123b69` |
| SSL.com TLS ECC Root CA 2022 | SSL Corporation, https://www.ssl.com/repository/ | `c32ffd9f46f936d16c3673990959434b9ad60aafbb9e7cf33654f144cc1ba143` |
| SSL.com TLS RSA Root CA 2022 | SSL Corporation, https://www.ssl.com/repository/ | `8faf7d2e2cb4709bb8e0b33666bf75a5dd45b5de480f8ea8d4bfe6bebc17f2ed` |
| GTS Root R1 | Google Trust Services LLC, https://pki.goog/repository/ | `d947432abde7b7fa90fc2e6b59101b1280e0e1c7e4e40fa3c6887fff57a7f4cf` |
| GTS Root R2 | Google Trust Services LLC, https://pki.goog/repository/ | `8d25cd97229dbf70356bda4eb3cc734031e24cf00fafcfd32dc76eb5841c7ea8` |
| GTS Root R3 | Google Trust Services LLC, https://pki.goog/repository/ | `34d8a73ee208d9bcdb0d956520934b4e40e69482596e8b6f73c8426b010a6f48` |
| GTS Root R4 | Google Trust Services LLC, https://pki.goog/repository/ | `349dfa4058c5e263123b398ae795573c4e1313c83fe68f93556cd5e8031b3c7d` |

## Build and test tools

JUnit 4 and org.json are used only to run tests. They are not part of the app.
