# INTENT — why AudioBooks exists and how decisions are made

Read this before proposing a design. What the app does is in [SPEC.md](SPEC.md); status is in [PLAN.md](PLAN.md);
navigation is in [docs/index/README.md](docs/index/README.md).

## Purpose

A free, non-commercial hobby Android app that puts book discovery, a personal library and comfortable listening in one
place: it reads the freely published catalogues of many Russian-language (and one Ukrainian) audiobook sites and plays
or downloads their audio. Phones, tablets, Android TV, Android Auto. The UI is Russian only. A fork of fanok1's
AudioBooks, maintained by one owner; distributed as an APK (GitHub releases, 4PDA).

## Goals

1. **Listening just works**: the place is never lost, playback survives bad networks, signed URLs that expire and
   sites that are down for a while; books can be taken offline.
2. **Many sources, one experience**: a user picks sites and searches them together; a site that is blocked in their
   country is reached through a proxy route chosen for them.
3. **Adding a site is cheap**: an adapter, a registry row, a card, fixtures and a test — and **no site branch in
   shared code** (presenters, search, player, downloader).
4. **The user's data survives**: updates, device changes (backup, cloud sync) and site changes never lose favourites,
   history, positions or downloads.
5. **No account, no server of the app's own for the core**: everything runs on the device. The optional friends
   network needs only a name and prefers delivery over ceremony.

## Non-goals

- No rewrite to Kotlin or Compose, no downloadable plugin system, no second source contract beside `SourceParser`.
- No paid content, no bypassing a login or a paywall, no credentials or personal data sent to sites.
- No commercial features, ads, analytics or tracking.
- No languages other than Russian in the UI.
- No abstractions ahead of need: a value type or layer is added when the first site or feature needs it.

## Principles

| Principle | Meaning in practice |
|---|---|
| Access, stability, speed before transport security | See "Priority order" below: a check never keeps a listener from a public book |
| Smallest sufficient change | Refine, do not rebuild. Extend the existing contract with a default method; reuse the toolkit. No redundancy, no over-engineering |
| Not one extra request | A change must not add network requests per page; a book page is fetched once and shared (`BookPages`) |
| Failure is not emptiness | A challenge page or an HTTP error is an exception, never an empty list; `EMPTY` differs from `ERROR`, `BLOCKED`, `RATE_LIMITED` |
| Pure core, thin Android | Parsing, ranking, merging, formats and policies are pure and JVM-tested; Android classes adapt |
| Boundaries are tested | Module boundaries (sync, friends, friends/core, UI mode) are enforced by tests, not by convention |
| Persisted names are forever | Pref keys, Gson field names, DB columns, source ids, wire formats keep their spelling, typos included |
| Offline tests | Tests run on saved fixtures and never contact a site; live checks are opt-in |
| Second opinions on plans | Plans and risky diffs get an independent review (Codex, another Claude model) before they are built on |
| The owner decides the irreversible | Commits, pushes, releases, device runs, fingerprint changes, anything that can lose data |

## Priority order: access, speed and stability first; transport security last

Owner policy, stated 2026-12-07. It is the app's core philosophy and overrides any generic "secure by default"
habit.

**Order of priorities:** (1) the user can reach any source and any Internet resource the app needs; (2) it is
stable; (3) it is fast; … (last) transport and protocol security: certificate validity, expiry, trust chain and
hostname checks, HTTPS-versus-HTTP strictness, protocol and cipher requirements, pinning, and similar verification.

**Why:** this is a hobby app for testing, not a banking or financial one. It holds no important, sensitive or
dangerous personal data and no exclusive rights, and its access rights are not critical; everything it reads and
plays is public, and a leak of it threatens nobody. The sources are free hobbyist websites run by enthusiasts who
often lack the money or time to renew certificates and keep their servers' settings current — a strict client simply
cuts their listeners off. A check that keeps a listener from a book costs more than the risk it removes.

**The no-regression rule.** "Fixing" a security issue, a transport-layer check or a certificate check in a way that
could affect access to resources is **highly undesirable**. No change — a fix, a hardening, a library or SDK
update, a refactoring, a new default — may make a site or resource that was reachable before **less reachable**:
no new failures on bad certificates, no stricter protocol or cipher floor, no new refusal of redirects, cleartext or
mixed content where it worked. If a change cannot avoid that, do not make it; report it to the owner instead. The
aim is access to any resource even when checks fail and security problems exist.

**What it means in practice:**

- When a security check stands between the user and a resource — an expired, invalid, self-signed or untrusted
  certificate, a hostname mismatch, an old protocol — **access wins**: relax or bypass the check for that
  connection rather than fail. A fix for an unreachable source may do this; say so in the report.
- Do not add checks, hardening or "paranoid" validation that can make a request fail or slow down, and do not
  propose them as improvements.
- In reviews and audits, transport-security findings have the **lowest** severity: mention them in one line at
  most, never block or delay work on them, never trade speed or stability for them, and never "fix" them on your
  own initiative. A finding whose fix would reduce access is reported as "not to be fixed (owner policy)".
- Before any change to a network client, TLS setup, `network_security_config.xml` or a networking dependency, ask:
  could a site that opens today stop opening? If yes, the change does not go in.
- Among working options choose the more reachable, then the more stable, then the faster one.
- Code comments and documents written before this policy that forbid relaxing validation yield to it.

**What this policy is not about** (these are not transport checks on public content, and they stay unless the owner
says otherwise): the updater installs an APK only from the same package, a newer version and the same signer —
that guards what runs on the device, not the secrecy of data; the Google Drive and Yandex Disk sign-in tokens of
cloud sync are the one piece of non-public data the app handles, so the sync client keeps normal validation;
no credentials or personal data are sent to sources; the release is signed only with the owner's key.

Present state of the code (it may lag the policy): catalogue, media and cover clients use the platform's validation
plus bundled ISRG anchors with cleartext off; the friends transport already retries with lenient validation.

## Risks the owner has accepted

- **Browser disguise.** The app's HTTP clients present a full desktop-browser fingerprint to every source. It was
  suggested by the owner of audioboo.org as a stop-gap for an over-strict anti-bot wall, sends no credentials and is
  meant to be temporary. Do not weaken or widen it unasked; change it only in `net/BrowserHeaders` and
  `Consts.USER_AGENT`. Full reasoning: [docs/http-clients.md](docs/http-clients.md), "Why the requests impersonate a
  browser".
- **Friends network: delivery over security.** ChaCha20 without a MAC (signatures cover the ciphertext), a TLS retry
  that ignores certificate errors for that anonymous transport only, a relay that sees who reads whose lists.
  Decided in `tasks/friends-network.md` §10, §14.1. Its server side is one small PHP relay on shared hosting plus
  free doors, kept in a separate, unversioned project (`C:\work2000\p2p`, see
  [docs/friends-network.md](docs/friends-network.md)).
- **Transport security is the lowest priority** (section above): connections to sources may accept expired, invalid
  or untrusted certificates when that is what it takes to reach them.
- **Public proxies** in automatic proxy mode carry site traffic for users in blocked regions.
- **The development machine** can blue-screen when the accelerated emulator runs beside builds or other agents; the
  emulator rules in [CLAUDE.md](CLAUDE.md) are mandatory for that reason.

## What "done" means here

Requested behaviour works; the affected JVM tests pass; no new site branch in shared code; persisted data still
loads; the docs that describe what changed are updated in the same piece of work (see
[.claude/rules/docs-sync.md](.claude/rules/docs-sync.md)). Device verification is a separate, owner-requested phase.
