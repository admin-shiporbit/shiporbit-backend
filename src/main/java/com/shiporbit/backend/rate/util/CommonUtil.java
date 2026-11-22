package com.shiporbit.backend.rate.util;

public final class CommonUtil {

    private CommonUtil() {
    }

    public static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
