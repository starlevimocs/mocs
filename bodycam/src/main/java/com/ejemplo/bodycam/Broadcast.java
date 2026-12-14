package com.ejemplo.bodycam;

/**
 * La camara de torneo (mod Arena) avisa por una propiedad del sistema que esta activa y que efectos
 * quiere: "full" (todo el bodycam), "clean" (sin grano, lineas, sello ni desenfoque) u "off" (nada).
 */
public final class Broadcast {
    private Broadcast() {
    }

    public static String mode() {
        return System.getProperty("bodycam.cam", "");
    }

    /** La camara de torneo esta activa. */
    public static boolean active() {
        return !mode().isEmpty();
    }

    public static boolean filterOff() {
        return "off".equals(mode());
    }

    public static boolean clean() {
        return "clean".equals(mode());
    }
}
