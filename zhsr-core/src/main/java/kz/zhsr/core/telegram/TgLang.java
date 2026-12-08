package kz.zhsr.core.telegram;

import java.util.List;

/**
 * Язык сообщений: ru, kk, en - как языки интерфейса zhsr-web. Значения usr.lang и tg_chat.lang.
 */
public final class TgLang {

    public static final String RU = "ru";
    public static final String KK = "kk";
    public static final String EN = "en";

    /** Все языки. */
    public static final List<String> ALL = List.of(RU, KK, EN);

    private TgLang() {
    }

    /**
     * Язык из кода языка: «kk», «kk-KZ», «en-US» - kk, en; пусто или другой язык - ru.
     */
    public static String of(String code) {
        if (code == null || code.length() < 2) {
            return RU;
        }
        String lang = code.substring(0, 2).toLowerCase();
        return ALL.contains(lang) ? lang : RU;
    }

    /** Код языка - один из {@link #ALL}. */
    public static boolean isValid(String code) {
        return code != null && ALL.contains(code);
    }
}
