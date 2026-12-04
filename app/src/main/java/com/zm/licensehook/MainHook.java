package com.zm.licensehook;

import java.lang.reflect.Method;
import java.util.Date;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * LSPosed-модуль для ZenMoney (ru.zenmoney.androidsub).
 *
 * Лицензия = подписка. Клиент решает её сам по полям User:
 *   o() -> paidTill,  s() -> subscription,  t() -> subscriptionRenewalDate.
 *   w()  : paidTill != null && paidTill >= now            -> "оплачено"
 *   u()  : subscription == "10yearssubscription" || paidTill - now > 1825 дней -> "навсегда"
 *   MoreInteractor считает PREMIUM/FREE напрямую по o() (порог 1095 дней).
 *   plugin.a(user) -> FREE/TRIAL/PAID/ENDLESS, a.b()/a.c() -> гейты плагинов.
 *
 * Основной хук — o() (+10 лет): от него зависят и w()/u(), и UI.
 * w(), u() и хелпер плагинов дублируются как страховка.
 *
 * Имена обфускации различаются между сборками одного и того же versionCode:
 *   Huawei 26.10 (1113): User = defpackage.iib, Date = defpackage.tn2, PluginVO = defpackage.ut7
 *   Play   26.10 (1113): User = defpackage.ejb, Date = defpackage.go2, PluginVO = defpackage.ou7
 * поэтому классы ищутся по списку кандидатов, а типы берутся из сигнатур методов,
 * а не из жёстко прописанных имён.
 */
public final class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "ZM-License: ";
    private static final String TARGET_PKG = "ru.zenmoney.androidsub";

    /**
     * Кандидаты имени класса User. ВАЖНО: R8 упаковал классы приложения в
     * default package, а jadx показывает их как "defpackage.<name>" — это лишь
     * отображение, реальное имя класса без пакета: "ejb", "iib".
     */
    private static final String[] USER_CANDIDATES = {
            "ejb", "iib",
            "defpackage.ejb", "defpackage.iib",
    };

    /** Kt-файл с хелпером: имя пакета сохраняется, класс переименовывается в a. */
    private static final String HELPER_CLASS = "ru.zenmoney.mobile.domain.interactor.plugin.a";

    private static final long TEN_YEARS_MS = 10L * 365 * 24 * 60 * 60 * 1000;

    private static Object sFakeDate;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (!TARGET_PKG.equals(lp.packageName)) return;

        Class<?> user = null;
        for (String name : USER_CANDIDATES) {
            user = XposedHelpers.findClassIfExists(name, lp.classLoader);
            if (user != null) {
                log("User = " + name + " (" + lp.processName + ")");
                break;
            }
        }
        if (user == null) {
            log("КЛАСС User НЕ НАЙДЕН (кандидаты: " + String.join(", ", USER_CANDIDATES)
                    + "). Сборка другая — прогони jadx и добавь имя в USER_CANDIDATES.");
            return;
        }

        hookPaidTill(user);
        hookBoolean(user, "w", "w() -> true (paid)");
        hookBoolean(user, "u", "u() -> true (lifetime)");
        hookPluginHelper(lp.classLoader, user);
    }

    /** o() = getPaidTill(): его значение кормит w()/u(), экран «Ещё» и состояние плагинов. */
    private void hookPaidTill(Class<?> user) {
        try {
            Method getter = user.getDeclaredMethod("o");
            final Class<?> dateCls = getter.getReturnType();
            final long fakeMs = System.currentTimeMillis() + TEN_YEARS_MS;
            sFakeDate = makeDate(dateCls, fakeMs);

            XposedHelpers.findAndHookMethod(user, "o", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (sFakeDate != null) p.setResult(sFakeDate);
                }
            });
            log("o() -> paidTill +10 лет (" + dateCls.getName() + ")");
        } catch (Throwable t) {
            log("не удалось подменить o(): " + t);
        }
    }

    private static Object makeDate(Class<?> cls, long ms) {
        try {
            return XposedHelpers.newInstance(cls, ms);
        } catch (Throwable ignored) { }
        try {
            return XposedHelpers.newInstance(cls, new Date(ms));
        } catch (Throwable ignored) { }
        return null;
    }

    private void hookBoolean(Class<?> cls, String method, final String label) {
        try {
            XposedHelpers.findAndHookMethod(cls, method, new XC_MethodReplacement() {
                @Override protected Object replaceHookedMethod(MethodHookParam p) {
                    return Boolean.TRUE;
                }
            });
            log(label);
        } catch (Throwable t) {
            log("hook " + cls.getSimpleName() + "." + method + " failed: " + t);
        }
    }

    /** Хелпер плагинов: типы определяем по сигнатурам, чтобы не зависеть от имён PluginVO. */
    private void hookPluginHelper(ClassLoader cl, Class<?> user) {
        Class<?> helper = XposedHelpers.findClassIfExists(HELPER_CLASS, cl);
        if (helper == null) {
            log("хелпер " + HELPER_CLASS + " не найден — плагины останутся на w()/u()");
            return;
        }

        Object endless = null;
        try {
            Method stateFn = null;
            for (Method m : helper.getDeclaredMethods()) {
                if (m.getName().equals("a") && m.getParameterTypes().length == 1
                        && m.getParameterTypes()[0] == user) {
                    stateFn = m;
                    break;
                }
            }
            if (stateFn != null) {
                Class<?> stateCls = stateFn.getReturnType();
                endless = XposedHelpers.getStaticObjectField(stateCls, "e"); // ENDLESS
                final Object result = endless;
                XposedHelpers.findAndHookMethod(helper, "a", user, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult(result); }
                });
                log("plugin.a(user) -> ENDLESS (" + stateCls.getName() + ")");
            } else {
                log("plugin.a(user) не найден — пропускаю");
            }
        } catch (Throwable t) {
            log("hook plugin.a(user) failed: " + t);
        }

        for (final String name : new String[]{"b", "c"}) {
            try {
                Method target = null;
                for (Method m : helper.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterTypes().length == 2
                            && m.getReturnType() == boolean.class) {
                        target = m;
                        break;
                    }
                }
                if (target == null) {
                    log("plugin." + name + "(plugin,user) не найден");
                    continue;
                }
                XposedHelpers.findAndHookMethod(helper, name,
                        target.getParameterTypes()[0], target.getParameterTypes()[1],
                        new XC_MethodReplacement() {
                            @Override protected Object replaceHookedMethod(MethodHookParam p) {
                                return Boolean.FALSE;
                            }
                        });
                log("plugin." + name + "(" + target.getParameterTypes()[0].getName() + ") -> false");
            } catch (Throwable t) {
                log("hook plugin." + name + " failed: " + t);
            }
        }
    }

    private static void log(String msg) {
        XposedBridge.log(TAG + msg);
    }
}
