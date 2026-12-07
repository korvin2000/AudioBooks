---
paths:
  - "app/src/main/res/**"
  - "app/src/main/AndroidManifest.xml"
  - "app/src/main/java/com/fanok/audiobooks/activity/**"
  - "app/src/main/java/com/fanok/audiobooks/fragment/**"
  - "app/src/main/java/com/fanok/audiobooks/adapter/**"
---

# UI and resources

Map: `docs/index/ui.md`.

- The UI is Russian only: user-visible text goes to `values/strings*.xml` in Russian; there is no `values-ru`.
- A layout can have several variants (`layout`, `-land`, `-sw600dp-land`, `-sw720dp-land`, `-television`). A control
  shared by the variants keeps its id and a compatible view type; a control a variant omits on purpose stays
  omitted, because code detects the variant by which views exist (null checks). Never add a dummy view.
- A drawer entry is added in three places: `menu/activity_main_drawer.xml` and `layout_nav_*` in both
  `layout-sw720dp-land/activity_main.xml` and `layout-television/activity_main.xml`.
- A theme attr is set in all three families (`AppTheme`, `LightAppTheme`, `AppThemeBlack`). Legacy screens override
  `getTheme()`; do not remove it.
- TV: gate behaviour on `ListFocus.isTv()`; lists use a `ListFocus.Keyed` adapter; only `ListFocus` and `AppThemes`
  may name `UiModeManager`.
- Custom views and `SliderPreference` are referenced by class name in XML; preference keys never change.
- Put logic into static or pure nested helpers that take their strings as arguments, and test those on the JVM.
- A new site's deep-link host goes into `LoadBook`'s intent filter in the manifest (the JVM guard only checks that
  the host occurs somewhere in the manifest).
