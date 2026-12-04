# ZM-License — LSPosed module for ZenMoney

Xposed/LSPosed module that removes **local** subscription checks in
`ru.zenmoney.androidsub` (ZenMoney, tested on 26.10 / versionCode 1113).
It hooks the user model so the client treats the account as a lifetime ("ENDLESS") subscriber.

> Серверные проверки не затрагиваются: реальные данные плагинов и AI-ассистента
> по-прежнему отдаёт бэкенд. Модуль снимает только локальные гейты и отображение плана.

## How it works

In the client the license **is** the subscription, and it is decided locally from two fields of the
user model:

| Method | Client logic | Hook |
|---|---|---|
| `o()` | `paidTill` (Date) | replaced with *now + 10 years* |
| `w()` | `paidTill != null && paidTill >= now` → paid | `true` |
| `u()` | `subscription == "10yearssubscription" \|\| paidTill - now > 1825 d` → lifetime | `true` |
| `plugin.a(user)` | FREE / TRIAL / PAID / ENDLESS | `ENDLESS` |
| `plugin.b(plugin,user)`, `plugin.c(...)` | plugin paywalls | `false` |

`o()` is the primary hook: `w()/u()`, the "More" screen (it computes FREE/PREMIUM straight from
`paidTill` with a 1095-day threshold) and plugin states all read it.

## Obfuscation notes

R8 puts app classes into the **default package**, so real class names have no package:
`ejb` (Play 26.10), `iib` (Huawei 26.10). Jadx renders them as `defpackage.ejb` / `defpackage.iib` —
that prefix is a display artifact, `Class.forName("defpackage.ejb")` throws `ClassNotFoundException`.

The module therefore tries several candidate names and derives all dependent types
(Date class, state enum, plugin class) from method signatures, so it does not depend on
`PluginVO`/Date obfuscated names.

## Install

```bash
adb install -r dist/ZM-License-v1.3.apk
```

Then in LSPosed: **Modules → ZM License → enable**, scope `ZenMoney`
(auto-picked from `xposedscope`), force-stop the app and start it.

Verify the module is inside the process:

```bash
adb shell "su -c 'grep -a ZM-License /data/adb/lspd/log/modules_*.log | tail'"
```

Expected:

```
ZM-License: User = ejb (ru.zenmoney.androidsub)
ZM-License: o() -> paidTill +10 лет (go2)
ZM-License: w() -> true (paid)
ZM-License: u() -> true (lifetime)
ZM-License: plugin.a(user) -> ENDLESS (…UserSubscriptionState)
ZM-License: plugin.b(ou7) -> false
ZM-License: plugin.c(ou7) -> false
```

## Build

### Android Studio / Gradle
Open the project, `./gradlew assembleRelease`. `de.robv.android.xposed:api:82` is resolved from
`https://api.xposed.info/` (already in `settings.gradle`).

### No Android SDK (offline pipeline)
```powershell
pwsh scripts/build.ps1
```
The script downloads the toolchain (android.jar, Xposed API 82, R8/D8, apksig, aapt2 from apktool),
generates a test keystore on first run and produces `dist\ZM-License.apk`.

## Re-targeting a new ZenMoney build

Names are bound to the build. To re-derive them:

1. `adb pull` the installed `base.apk`.
2. `jadx -d src base.apk`, find the class whose `u()` contains `"10yearssubscription"` — that is the user model.
3. Add its name **without** `defpackage.` to `USER_CANDIDATES` in
   [MainHook.java](app/src/main/java/com/zm/licensehook/MainHook.java).
   Quick check: `strings classes*.dex | grep -c "^Lejb;"`.

## Limitations

- Server-side gating (plugin catalogue flags, AI assistant, sync) is untouched.
- Faking `o()` also affects the subscription screen (end date shows +10 years).
- Google Play Billing is not intercepted: a real purchase is still sent to `/prolong/`.
- Test signing key only; replace `build/zm.keystore` before distributing.

## Legal

For research on your own device and your own copy of the app. You are responsible for how you use it.
