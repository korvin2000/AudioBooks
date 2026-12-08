# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

AudioBooks — a free Android app (Java 8 source level, Gradle 8.13, AGP 8.13.2, JDK 17, single module `app`) that
browses, searches, plays and downloads audiobooks from 44 public catalogue sites. Application id `com.fanok.books`,
Java package `com.fanok.audiobooks`. The UI and much of the design notes are Russian. The owner's rules below
(browser disguise, build, emulator, git) are mandatory and stay in Russian as written.

## Navigation — read a map, not the tree

| Need | Read |
|---|---|
| Where to look for a task | `docs/index/README.md` (hub: task → area map → files) |
| Why / what / status | `INTENT.md`, `SPEC.md`, `PLAN.md` |
| A class or keyword | Grep `docs/index/classes.md` (generated, one line per class) |
| Which document covers X, which are stale | `docs/index/docs-map.md` |
| Tests, fixtures, helpers | `docs/index/tests.md` |
| Build, signing, CI, release, device debugging | `docs/howto.md` (by section) |
| Machine and emulator | `C:\work\audiobook\readme.md` |

Token discipline: exclude `.claude/worktrees/`, `build/`, `tmp/`, `info/`, `example/` from searches (the worktrees
are copies of this tree). Never read whole: `MediaPlayerService.java`, `BookActivity.java`, `tasks/plan.md`,
`tasks/friends-network*.md`, `search-*.md` — Grep the symbol or the headings and read one section. Names that look
like typos (`interface_pacatge`, `sorce_books`, `CookesExeption`, `…Addapter`, `reting`) are real: search for them
as written. Stored ones (pref keys, Gson fields, DB columns, intent-extra values) must never change; Java symbols
are not renamed in passing.

## Architecture in one screen

MVP (Moxy) over a source-adapter engine; details and invariants in `SPEC.md`.

- **UI → presenter → model**: `activity/`, `fragment/`, `adapter/` → `presenter/` (contracts in `interface_pacatge/`)
  → `model/` (RxJava 2: io → main).
- **Sources**: `model/` → `search/Provider` (enum registry, one row per site) → `source/<Site>` implementing
  `SourceParser` (6 abstract methods + ~45 defaults, most meaning "feature absent"). Fetch through `net/SiteHttp`,
  parse in pure static methods tested on fixtures. **Never add a site branch outside the adapter.**
- **Network**: `net/BrowserHeaders` (the fingerprint), `net/AppProxy` (per-site proxy route), the shared OkHttp client
  built in `App.onCreate`; separate clients for sync, friends, region, updater.
- **Playback**: `service/MediaPlayerService` (one ExoPlayer, MediaSession, Android Auto) ← `BookPresenter`;
  downloads via Media3 + `util/DownloadUtil`; the place is a checkpoint in the `STORAGE` prefs.
- **Data**: Room `audioBooksDB` v21 (`room/`, schemas in `app/schemas/`), SharedPreferences, Gson POJOs.
- **Self-contained modules** with test-enforced boundaries: `sync/` (Google Drive, Yandex Disk), `friends/` +
  `friends/core` (plain Java) + `friends/ui`, `update/`. The friends network's relay, protocol spec and reference
  code live in a separate repository, `C:\work2000\p2p` — see `docs/friends-network.md`.

## Priorities — owner policy

Access to any source, then stability, then speed; **transport and protocol security come last** (certificate
validity, expiry, trust and hostname checks, HTTPS strictness, pinning). This is a hobby app over public data: when
a check stands between the listener and a resource, access wins — relax or bypass it rather than fail; do not add
hardening that can fail or slow a request; treat transport-security findings as lowest severity (one line, never a
blocker).

**Do not fix security issues, transport checks or certificate checks if the fix could affect access — that is
highly undesirable.** The sources are free hobbyist sites whose owners often cannot renew certificates or update
servers in time. No change (fix, hardening, dependency or SDK update, refactoring, new default) may make a
previously reachable site or resource less reachable; if it would, leave it and tell the owner.

Not covered by this: the updater's package/signer check, the cloud-sync sign-in tokens, never sending credentials
to sources, release signing. Full text and reasons: `INTENT.md`, "Priority order".

## Docs stay true

After changing code or requirements, update the docs the change invalidates in the same piece of work — table in
`.claude/rules/docs-sync.md`. A Stop hook (`.claude/hooks/docsync.py`) lists them once per area; it does not see
shell edits. `docs/index/classes.md` is generated: `python tools/docmap/gen_classes.py`, never by hand.

## Assistants and advisors

Route subagents by the tiers of the user's global CLAUDE.md. For research, mapping and review the owner asked for
Opus 5.5 at `xhigh` (`t4`) as assistant and, through `codex:codex-rescue`, Codex `gpt-6.2-sol` at `xhigh` for
simpler questions or `gpt-6.2-astra` at `high` for complex ones (read-only, advise only). Every brief must say: no
emulator, no `adb`, no Gradle unless the task is exactly one build, do not read `keystore.properties`.

# AudioBooks — правила для агентов

План и статус — `PLAN.md` и `tasks/plan.md` §12, `tasks/todo.md`, `tasks/open-issues.md`. Как устроен движок
источников и как добавить сайт — `docs/index/source-engine.md` и `docs/howto.md` («Adding an audiobook site»).

## HTTP-клиенты притворяются браузером — осознанный риск владельца

HTTP-клиенты приложения представляются обычным десктопным браузером (полный отпечаток Chrome; Firefox/мобильный —
когда проверенная сессия сайта такая): `User-Agent` плюс все заголовки, которые этот браузер реально шлёт
(`net/BrowserHeaders`). Это **сознательное решение владельца**, а не недосмотр. Зачем и какой риск владелец берёт на
себя — подробно в `docs/http-clients.md`, раздел «Why the requests impersonate a browser — a deliberate,
owner-accepted risk». Коротко:

- Некоторые бесплатные источники (прежде всего `audioboo.org`) стоят за чрезмерной anti-bot-стеной Cloudflare. Владелец
  сайта на связи, признал проверки избыточными, обещал смягчить и **как временное решение сам предложил** представляться
  обычным браузером, чтобы пользователи не теряли доступ к бесплатным книгам.
- Отпечаток выставлен в общих стеках, поэтому идёт на **все** источники, не только audioboo. Владелец принимает это для
  некоммерческого хобби-приложения, читающего только свободно опубликованный контент.
- Не отправляются никакие учётные данные, токены или личные данные — только стандартные заголовки запроса. Это не обход
  аутентификации и не доступ к платному; инварианты приватности ниже по `docs/http-clients.md` не меняются.
- Маскировка задумана **временной** (пока audioboo не снимет проверки) и требует сопровождения: `Consts.USER_AGENT` и
  производные client hints поднимать вместе с версиями браузера.

Не ослаблять и не расширять эту маскировку без просьбы владельца; менять отпечаток — только в `net/BrowserHeaders` и
`Consts.USER_AGENT`, сохраняя согласованность UA и заголовков (иначе стена ловит именно рассогласование).

## Сборка и тесты

Окружение загружать в той же команде PowerShell, что и сборку (переменные не сохраняются между вызовами). Удобнее всего
обёртка `g.ps1`: загружает JDK/SDK, запускает Gradle без демона (`--no-daemon`, память освобождается сразу), пишет
полный лог в `build/g.log` и печатает только итоговые строки (ошибки, сводку тестов, BUILD):

```powershell
powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/g.ps1 C:/work2000/AudioBooks :app:testDebugUnitTest
```

или напрямую:

```powershell
. "C:/Users/user/AppData/Local/audiobook-audit-tools/environment.ps1"; Set-Location C:/work2000/AudioBooks; .\gradlew.bat :app:testDebugUnitTest --console=plain -q
```

Задачи Gradle (после `g.ps1 C:/work2000/AudioBooks`):

| Задача | Что делает |
|---|---|
| `:app:testDebugUnitTest` | все JVM-тесты (~2040) |
| `:app:testDebugUnitTest --tests "com.fanok.audiobooks.net.AppProxyTest"` | один класс; `…Test.method` — один метод |
| `:app:lintDebug` | Android lint (ошибки валят сборку) |
| `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` | то же, что CI (`.github/workflows/build.yml`) |
| `:app:assembleRelease` | подписанный release APK (нужен `keystore.properties`) |
| `:app:connectedDebugAndroidTest` | инструментальные тесты — только с разрешения владельца (п. 5, 7 ниже) |

Тесты не ходят на сайты: разбор проверяется на сохранённых страницах `app/src/test/resources/fixtures/<site>/`;
помощники и «сторожевые» тесты — `docs/index/tests.md`.

- Одна сборка Gradle за раз. Не запускать Gradle параллельно в разных копиях проекта (git worktree, копии во временных
  папках): каждая поднимает свой демон (`-Xmx1536m`) и свои процессы R8/lint. После прямого запуска —
  `.\gradlew.bat --stop`. Собирать пачкой: один прогон, когда законченный кусок готов, а не после каждой правки.
- Не запускать `gradlew clean`: он стирает собранные APK и улики. `assembleRelease` и так очищает
  `app/build/outputs/apk/release` целиком: нужные APK хранить в `test-apk/` (git их не видит).
- Release подписывается ключом из `keystore.properties` (не коммитится, пароли не читать и не выводить).

## Эмулятор: как не уронить систему

**История.** Эмулятор (`audiobook_audit_api34`, `emulator-5554`) ускоряется драйвером ядра Google **AEHD 2.2**
(`aehd.sys`, служба `aehd`). Без ускорения сам процесс эмулятора падал (`0xC0000005` в `qemu-system-x86_64`), с AEHD он
работает, но драйвер ядра делает сбой системным:
- в октябрьских аудитах (`C:\work\audiobook\notes\worker-rules*.md`) ускоренный эмулятор уже **ронял ОС, когда с ним
  работали параллельно**; с тех пор правило: рабочие агенты не запускают эмулятор и не вызывают `adb`, проверку на
  устройстве делает только оркестратор, один, одной последовательной фазой в конце, когда больше ничего не работает
  (`progress-3-issues.md`);
- 30.10.2026 в 18:11 это повторилось: синий экран `0x3B SYSTEM_SERVICE_EXCEPTION` (`c0000005`, нарушение доступа в коде
  ядра; дамп `C:\Windows\MEMORY.DMP`), когда агенты гоняли эмулятор через `adb`, а рядом шли другие workflow с
  несколькими сборками Gradle и живыми проверками сайтов.

Правила обязательны для основной сессии, субагентов и workflow.

1. **Субагенты и workflow не запускают эмулятор и не вызывают `adb`** — писать это в каждый бриф. Проверку на
   устройстве делает только основная сессия сама, и только когда владелец её попросил.
2. **Одна фаза на устройстве, в конце, без соседей.** Перед ней дождаться окончания всех агентов, workflow, сборок и
   живых проверок; остановить демоны Gradle (`.\gradlew.bat --stop`). Пока работает эмулятор — никаких сборок Gradle,
   lint, R8, бенчмарков и фоновых агентов. Нужна сборка — сначала остановить эмулятор (п. 6).
3. **Только один эмулятор.** Сначала проверить, что уже запущено:
   ```powershell
   . "C:/Users/user/AppData/Local/audiobook-audit-tools/environment.ps1"; adb devices -l; Get-Process qemu-system*, emulator* -ErrorAction SilentlyContinue
   ```
   Если `emulator-5554` есть — использовать его. Второй экземпляр, второй AVD, второй порт не запускать никогда.
4. **Запуск — только штатно**, с проверенными параметрами (ускорение on, 2 ГБ, 2 ядра, без окна и звука):
   ```powershell
   powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/emu.ps1 start
   powershell -NoProfile -File C:/Users/user/AppData/Local/audiobook-audit-tools/emu.ps1 wait
   ```
   `start` вызывает `start-audit-emulator.ps1` (проверяет ускорение и переиспользует `emulator-5554`), `wait` ждёт
   `sys.boot_completed` не дольше 8 минут и отключает анимации. Не менять `-memory`, `-cores`, `-gpu`, не использовать
   `-accel off`, `-wipe-data`, снапшоты, окно, звук. Если `emulator -accel-check` не сообщает, что AEHD работает, —
   эмулятор не запускать, сообщить владельцу.
5. **Шаги `emu.ps1` для этого репозитория:** только `start`, `wait`, `status`, `stop`. Шаг `smoke` написан для старого
   репозитория `C:\work\audiobook`: он удаляет приложение и ставит пакет `com.fanok.audiobooks`, а здесь пакет
   `com.fanok.books`. Шаг `connected` (`connectedDebugAndroidTest`) ставит debug-сборку, что требует удаления
   приложения, — только с разрешения владельца и с `-Dir C:/work2000/AudioBooks`.
6. **Короткий сеанс и обязательная остановка.** Ограниченный список шагов, без бесконечных циклов скриншотов и
   `screenrecord`; скриншоты — `adb shell screencap -p /sdcard/x.png` и `adb pull` (PowerShell 5.1 портит двоичный
   вывод через `>`). В конце — `emu.ps1 stop` (`adb -s emulator-5554 emu kill`) и проверить, что `emulator-5554`
   пропал из `adb devices`. Процесс `qemu-system-*` не убивать принудительно, если он не завис.
7. **Данные приложения на эмуляторе не трогать:** без `adb uninstall`, `pm clear`, `-wipe-data`. На эмуляторе стоит
   release-сборка с ключом владельца: ставить только release APK этим ключом (`adb install -r` сохраняет данные).
   Debug APK и `connectedDebugAndroidTest` требуют удаления приложения — только с разрешения владельца.
8. **Если машина упала:** эмулятор снова не запускать; посмотреть причину
   (`Get-WinEvent -FilterHashtable @{LogName='System'; Id=1001,41} -MaxEvents 5`) и сообщить владельцу.

AEHD снимается с поддержки Google 31.12.2026; рекомендованная замена — Windows Hypervisor Platform (WHPX). Переход
требует прав администратора и перезагрузки — только по решению владельца. Подробности о машине, AVD и восстановлении
эмулятора — `C:\work\audiobook\readme.md` («Running and managing the emulator», «Why the emulator crashed»).

## Git

Коммит и push — только по просьбе владельца. Основная ветка — `master`, слияния веток — `--no-ff` с сообщением
`Merge branch '<ветка>': <что вошло>`.
