# Book servers

The **Book servers** tab has one box, **Add a book server**. It accepts catalogs that speak OPDS 1.2 (an Atom feed of books). There are two kinds of address:

- **Home address.** `http://` followed by a private IPv4 number (10.x.x.x, 172.16 to 172.31, or 192.168.x.x), with an optional port and path, for example `http://192.168.1.20:8083`. Typed without `http://`, a private number is treated as a home address. The app asks you to confirm the first time, because the connection is not encrypted. A home address never stores or sends a login.
- **Web address.** `https://` followed by a name or an IP address. Typed without a scheme, a name is treated as `https://`. A login is allowed and is stored encrypted on the device. A plain `http://` address with a name or a public IP is refused.

Addresses with a user name inside them, such as `http://user@host`, are refused.
