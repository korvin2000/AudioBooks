# Map: UI layer and resources

Packages `activity/`, `fragment/`, `adapter/`, `widgets/`, `android_equalizer/` under
`app/src/main/java/com/fanok/audiobooks/`, plus `app/src/main/AndroidManifest.xml` and `app/src/main/res/` (`:N` is a
line as of 8.6.5 — re-grep before relying on it). Class one-liners: [classes.md](classes.md). Hub:
[README.md](README.md). Presenters and contracts: [core-data.md](core-data.md).

## Structure

- `MainActivity` is the shell of the drawer sections: it swaps fragments in `R.id.container` through `showFragment`;
  the FragmentManager back stack is the only navigation state. Book screen, search, timer, car mode and utility
  screens are separate activities.
- Phone: `DrawerLayout` + `NavigationView` (`menu/activity_main_drawer`). `layout-sw720dp-land` and
  `layout-television`: a permanent side menu `liner_nav_view` of `TextView`s `layout_nav_*`.
- **Layout variant is detected by which views the inflated layout has**, not by screen size. TV at runtime:
  `adapter/ListFocus.isTv()`. Grid columns: `R.integer.isTablet` (0/1/2) × orientation.
- Themes: three style families `AppTheme` (dark, default), `LightAppTheme`, `AppThemeBlack`, each with
  `.NoActionBar`, `.SwipeOnClose`, `.NoAnimTheme`, `.Popup`; chosen by `pref_theme`; night mode via
  `AppThemes.applyNightMode`; every activity wraps its context with `FontScale.wrap`.
- **Russian only**: default `values/` are Russian, no `values-ru`; `resourceConfigurations ['ru']`.

## Screens

| Screen | Class | Presenter | Main layouts / menu |
|---|---|---|---|
| Shell, drawer | `MainActivity` | `MainPresenter` | `activity_main` (+sw720dp-land, television), `app_bar_main`, `content_main`; `activity_main_drawer` |
| «Аудиокниги», «Жанры», «Авторы», «Исполнители», collections | `BooksFragment` | `BooksPresenter` | `fragment_books`, `books_recycler_item(_big)`, `genre_recycler_item`; `books_source_options_menu` |
| «Источники», site card | `SourcesFragment`; `SourceActivity` → `SourceCardFragment` | — | `fragment_sources` (+sw600dp-land), `fragment_source_card`, `source_card_*` |
| «Избранное», «История», «Загруженные» | `FavoriteFragment` (`TABLE_FAVORITE/HISTORY/SAVED`) | `FavoritePresenter` | `fragment_favorite`; `favorite_options_menu` |
| Избранное → Авторы/Чтецы, Жанры | `FavoritePeopleFragment`, `FavoriteGenresFragment` | `FavoritePeoplePresenter` (plain class) / — | `fragment_favorite` |
| «Загрузки» | `ClearSavedActivity` | `ClearSavedPresenter` | `activity_clear_saved`, `item_download` |
| «Настройки» (7 groups), «О программе» | `SettingsFragment`, `AboutFragment`; sync group → `sync.SyncSettingsFragment` | — | `xml/preferences.xml`, `xml/about_preferences.xml`, `xml/sync_preferences.xml` |
| «Сеть друзей» | `friends.ui.FriendsSection` ([friends.md](friends.md)) | — | `friends_*` |
| Book screen | `BookActivity` (2.6k lines) | `BookPresenter` | `activity_book` + `player` (each +sw600dp-land, +television); `book_activity_options_menu` |
| Book tabs | `DescriptionBookFragment`, `ComentsBookFragment`, `SeriesBookFragment`, `OtherArtistFragment`, `OtherSourceFragment`, `FavoritesTabFragment` | `BookDescription`/`BookComents`/`BookSeries`/`OtherArtist`Presenter; last two none | `fragment_book_*` |
| Search | `SearchableActivity`, its list of recordings and sites `NarrationsDialog` | `SearchbalePresenter` | `activity_searchable` (+tv), `search_*` |
| «Таймер сна» | `SleepTimerActivity`; `SleepTimerDialog` on TV | `SleepTimerPresenter` | `activity_sleep_timer`, `dialog_stepper` |
| «Режим авто», «Эквалайзер» | `CarModeActivity`, `DialogEqualizerFragment` | — | `activity_car_mode` (+land), `dialog_fragment_equalizer` (+land) |
| «Родительский контроль», import, mail, narrator card | `ParentalControlActivity`, `ActivityImport`, `ActivitySendEmail`, `NarratorActivity` | `ImportPresenter` for import | `activity_*` |
| Browser check, 4pda login, deep link | `ActivityCookies`, `ForumLoginActivity`, `LoadBook` | — | `activity_cookies`, `load_book_activity` |

Helpers worth knowing: `activity/BookFavorites`, `BookLinks`, `BookmarkSheet`, `CoverPlayer`, `DialogQueue`
(first-launch dialogs one at a time); `adapter/AudioAdapter` (chapters), `SectionsPagerAdapter` (book tabs, stable
ids), `ListFocus` (TV remote row memory), `FairRow` + `NameFit` (author/reader line), `ExpandableText`;
`fragment/FavoritesSwitcher`, `SourceActions` (undoable source changes), `SourceTexts` (pure text rules),
`SourceMenu`; `widgets/ExternalWidgetsProvider` + `SessionMirror` + `NowPlaying` (GENESIS launcher widgets; exported
provider that checks the caller and the user's consent); `android_equalizer/Settings` (mutable static state shared by
the service and the dialog).

## Flows

1. **Launch.** `MainActivity.onCreate` (`AppThemes.apply` before `super`; drawer or side menu) → `onStart` reads
   `startFragment` or `pref_start_screen` (through `MainPresenter.startScreen`: its stored 7 is «Загруженные», not
   `FRAGMENT_SETTINGS`) → `MainPresenter.startFragment` →
   `showFragment(BooksFragment.newInstance(…), "audioBook")`. First-launch dialogs go through `DialogQueue`.
2. **Book tap → player.** `BooksFragment.onItemSelected` → `BooksPresenter.open` → `BookActivity.startNewActivity`
   (parental PIN gate; the book as Gson JSON in `ARG_BOOK`) → `BookPresenter`. Chapter tap →
   `BookPresenter.playAudio` → `MediaPlayerService.start(Request)` + `bindService`. Service → UI: package-scoped
   broadcasts (`Broadcast_SET_PROGRESS`, `SET_IMAGE`, `SET_SELECTION`, `SET_TITLE`, `SHOW_EQUALIZER`), receivers
   registered in `onStart` as `RECEIVER_NOT_EXPORTED`. UI → service: action constants in `BookPresenter`. Deep link:
   `LoadBook` → `bookUrl`/`linkIn` → `BookPOJO.getDescription` → `BookActivity.startNewActivity`.
3. **A setting changes.** Most preferences are read where used, on resume. `pref_theme` → `applyNightMode` +
   `recreate()`; font scale → `App::recreateActivities`; toolbar and player buttons → `BookActivity.onResume` →
   `rebuildMenu`/`layoutToolbar`, `bindTopSideButtons`. `SettingsFragment` registers its listener only between
   `onResume` and `onPause`; groups open via `onNavigateToScreen` (bypasses `showFragment`).
4. **TV focus.** The side-menu entry is remembered (`mSectionFrom`); `takeSectionFocus` focuses the new screen's
   first row; `ListFocus.beforeUpdate`/`afterUpdate` wrap each data swap; `TvSeekBar` commits when focus leaves;
   hold play 2.5 s to switch books; `SleepTimerDialog` replaces the activity on TV.
5. **Folded/open player.** Phone `player.xml` is a `BottomSheet`; sw600dp-land and TV players are side panes with no
   `*Top` views. «Кнопки плеера»: prefs `seekButtonsPref`, `chapterButtonsPref`, `seek_mode` (smooth/single/double) →
   `bindTopSideButtons`; one of the two checkboxes is always forced on; a tap seeks by a `SeekStep`, a hold scrubs.
   `CoverPlayer` reuses `bindControls`.

## Resources

| Need | File |
|---|---|
| Strings | `values/strings.xml` + `strings_{sources,friends,proxy,downloads,favorites,history,bookmarks,sleep_timer,auto,sync,widgets,errors,now_playing,person_search,people_star,book_description,book_toolbar}.xml` |
| Setting value arrays | `values/arrays.xml` |
| Themes, styles | `values/styles.xml` + `styles_{sources,car_mode,sleep_timer,friends}.xml`; theme attrs in `attrs.xml` must be set in all three families |
| Colours | `colors.xml`, `colors_sources.xml` (+`values-night`), `values-notnight-v31/colors.xml`, `values-v31/styles.xml` (splash) |
| Dimensions, ids | `dimens.xml` (+sw600dp, sw720dp, w600dp, w820dp); `ids.xml` (menu ids filled in code) |
| Preference screens | `xml/preferences.xml` (7 `group_*` screens; keys stay unchanged), `about_preferences.xml`, `sync_preferences.xml` |
| Menus | `menu/*` (12) |
| Other xml | `shortcuts.xml` (hardcodes `com.fanok.books` and `FRAGMENT_*` 5 and 8), `searchable.xml`, `automotive_app_desc.xml`, `backup_rules.xml`, `data_extraction_rules.xml`, `network_security_config.xml`, `update_paths.xml`, `pin_entry.xml` |
| Layout qualifiers | `layout-land` (car mode, description, cover player, equalizer), `layout-sw600dp-land` (book, player, sources panes), `layout-sw720dp-land` (`activity_main`), `layout-television` (13 files) |

View binding is enabled, but 71 layouts opt out (`tools:viewBindingIgnore="true"`) and are used through
`findViewById` with null checks. **Controls shared by the variants of a layout keep the same id and a compatible
view type; a control that a variant omits on purpose stays omitted** — the code tells variants apart by those
absences (no `previousTop` = the tablet/TV player that cannot collapse). Never add a dummy view to "complete" a
variant. Ids mix legacy names (`name_curent`, `dowland`, `liner_nav_view`) with camelCase.

## Invariants and traps

- Two theming mechanisms: `AppThemes.apply` before inflation (new screens); legacy screens call `setTheme` after
  `setContentView` and override `getTheme()` (`BookActivity`, `LoadBook`, `SearchableActivity`, `ActivityImport`,
  `ActivitySendEmail`, `ClearSavedActivity`, `SleepTimerActivity`). Removing the override breaks theming.
- Only `ListFocus` and `AppThemes` may name `UiModeManager`, through the application context (`UiModeBoundaryTest`).
- The book view interface is named `Activity` (`interface_pacatge.book_content.Activity`), shadowing
  `android.app.Activity`.
- Exported surface: `LoadBook` always re-checks the parental PIN; internal broadcasts are `setPackage` +
  `RECEIVER_NOT_EXPORTED`.
- Static UI state: `BookActivity.showingView`/`sShowingOwner` (read by `LoadBook`), `MainActivity.closeApp`,
  `MainActivity.batteryAsked` (the battery question at most once a process), equalizer `Settings`.
- `MainActivity.showFragment` replaces the root listing in place, relying on `BooksFragment.ARG_OPENED_URL` and the
  tag `"searchebleBooks"`.
- Stored values keep their spelling: pref key `sorce_books`, intent-extra string values (`EXSTRA_FRAGMENT` holds
  `"startFragment"`). Misspelled Java symbols (`…Addapter`) are not stored data, but are not renamed in passing.
- Custom views are referenced by class name in XML: `SliderPreference`, `FairRow`, `SourceSegmentsView`,
  `AnalogController`, `TvSeekBar`, `SpectrumView` — a rename must touch the XML.
- «Сейчас играет» (first, only once a book was played: `MediaPlayerService.playedBook`) and «Поиск»
  (`MainActivity.showSearch`) open screens of their own: never checked, the section on screen stays marked. On a TV the
  focus starts on «Аудиокниги» below them.
- The book screen's «Настройки панели…» opens «Панель книги» as the root of a new `MainActivity`: Back returns to the
  book.
- A disabled site (`Sources.PREF_DISABLED`, «Отключённые источники», a non-persistent `MultiSelectListPreference`
  that `SettingsFragment` stores through `Sources.setDisabled`) is in no source list; its card, reached from a book
  or a related site, has index -1 in `Sources.all()`: no catalog button, a dead switch and place, related «отключён».
- Some Russian strings are hardcoded in Java (`BookActivity`, `ClearSavedActivity`).
- The TV side menu has no «Источники» entry while sw720dp has one (intent unknown). `adapter/ClearSavedAdapter`
  (which inflates `clear_saved_recycler_item`) and `menu/confirm_options_menu` have no callers found (probably dead;
  unverified).

## To change X, touch

| Change | Files |
|---|---|
| Drawer section | `menu/activity_main_drawer.xml` + `layout_nav_*` in **both** `layout-sw720dp-land` and `layout-television` `activity_main.xml` + `MainPresenter.onItemSelected` + a fragment that marks itself. As a start screen also `Consts.FRAGMENT_*`, `arrays.xml settings_start_screen_*`, `MainPresenter.startFragment` |
| Activity | manifest entry (`configChanges="locale\|uiMode"`, `SwipeOnClose`), `FontScale.wrap` in `attachBaseContext`, `AppThemes.apply` before `super.onCreate`, `Slidr.attach` |
| Setting | `xml/preferences.xml` (right group) + strings/arrays + side effects in `SettingsFragment.onCreatePreferences` + read where used on resume; sync → `sync/SyncedSettings`. A book-toolbar action also: `book_activity_options_menu`, `BookActivity.TOOLBAR_ITEMS/KEYS/DEFAULT`, the `book_toolbar` screen |
| Menu item | menu XML + `BookActivity.onOptionsItemSelected` → `BookPresenter.onOptionsMenuItemSelected`; fragments use a `MenuProvider` |
| TV layout | `layout-television/<same name>` with the shared controls' ids, `@drawable/focusable` backgrounds, behaviour gated on `ListFocus.isTv()`, a `ListFocus.Keyed` adapter |
| Site deep link | the host in **`LoadBook`'s** deep-link filter in `AndroidManifest.xml` (`SourceContractTest` only checks that the host occurs somewhere in the manifest) |

## Tests

Plain JVM tests on pure static helpers only (no Robolectric, no UI or instrumented tests for this area):
`activity/` (`DialogQueueTest`, `LoadBookTest`, `ActivityCookiesTest`), `adapter/` (`NameFitTest`,
`SourcesAdapterTest`, `SeriesListAddapterTest`), `fragment/` (`SourceTextsTest`, `Source*Test`,
`CustomProxyDialogFragmentTest`), `widgets/ExternalWidgetsTest`, `android_equalizer/SettingsTest`, plus
`UiModeBoundaryTest`, `FontScaleTest`. Pattern to follow: put logic in static or pure nested helpers that take their
words as arguments (`fragment/SourceTexts`).
