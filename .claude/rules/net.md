---
paths:
  - "app/src/main/java/com/fanok/audiobooks/net/**"
  - "app/src/main/java/com/fanok/audiobooks/Consts.java"
  - "app/src/main/java/com/fanok/audiobooks/App.java"
  - "app/src/main/java/org/jsoup/helper/**"
  - "app/src/main/res/xml/network_security_config.xml"
---

# HTTP clients

Read `docs/http-clients.md` ("Invariants", "Where to change things") and `docs/index/net-search.md` first.

- The browser fingerprint is a deliberate, owner-accepted risk. Do not weaken, widen or "clean up" it unasked.
  Change it only in `net/BrowserHeaders` and `Consts.USER_AGENT`, keeping UA and headers consistent.
- A site's own UA and cookies go to that site's host only. Never send credentials or personal data to a site.
  Catalogue and media clients leave `Accept-Encoding` to the stack. Never log a full media URL (signed): host and
  status only.
- **Owner policy (INTENT.md, "Priority order"): access, stability and speed outrank transport security.** If a
  certificate (expired, invalid, untrusted, wrong host) or a protocol check keeps the app from a source, relax or
  bypass the check for that connection instead of failing, and say so in the report. Do not add validation or
  hardening that can fail or slow a request.
- **No access regression.** Fixing a security issue, a transport check or a certificate check in a way that could
  affect access is highly undesirable: the sources are free hobbyist sites that often cannot renew certificates or
  update servers in time. A change here (including a jsoup, OkHttp, Media3, `targetSdk` or
  `network_security_config.xml` change) must not make a site that opens today stop opening or open less reliably.
  If it would, do not make it; report it to the owner as "not fixed by policy". Keep validation only for the cloud-sync client (it carries the user's
  Google/Yandex tokens) and the updater's package/signer check.
- Present state: catalogue, media and app clients use platform TLS validation plus the anchors of
  `network_security_config.xml` (system + ISRG; `IsrgRootTest` pins their hashes), cleartext off. The anonymous
  friends transport (`friends/Relay`, `DiskWindow`) already retries with lenient validation, UA `tropa/1`,
  `Accept-Encoding: identity`.
- `AppProxy.install` runs before any OkHttp client is built; every route change installs a new `Selector`. An
  unknown host follows the proxy mode; a known source in the direct set bypasses it; a book's media follow the
  book's source.
- Each special client keeps its own route: `region/DirectNet` and cloud sync are direct and cookie-free;
  `ProxyFinder` fetches lists directly but checks a candidate through that candidate; the updater starts on the
  shared client and falls back to a proxy and a device route.
- `App.onCreate` order matters: `Sources.load` → `AppProxy.install` → `Friends.install` → `CloudSync.install` →
  OkHttp → `DownloadManager`.
- `OkHttpExecutor` sits in jsoup's package on purpose and is tied to the pinned jsoup version.
