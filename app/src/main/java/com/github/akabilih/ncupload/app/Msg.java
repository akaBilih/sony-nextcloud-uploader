package com.github.akabilih.ncupload.app;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spanish text for the messages the engine builds in English (setup problems, refusals), when the camera is set to
 * Spanish. Same table as the phone page (assets/web/app.js). Anything not listed is shown as it is.
 */
final class Msg {
    private static final String[][] ES = {
            {"^no server configured$", "falta añadir un servidor"},
            {"^no account configured$", "falta añadir una cuenta"},
            {"^no rule configured$", "falta crear una regla"},
            {"^no account enabled$", "No hay ninguna cuenta activada: actívala desde el móvil"},
            {"^account (.*?) has no rule$", "la cuenta $1 no tiene ninguna regla"},
            {"^an upload is running: stop it first$", "hay una subida en marcha: párala primero"},
            {"^server (.*?): (.*)$", "servidor $1: $2"},
            {"^account (.*?): its server is missing$", "cuenta $1: su servidor no existe"},
            {"^account (.*?): user is empty$", "cuenta $1: falta el usuario"},
            {"^account (.*?): app password not set$", "cuenta $1: falta la contraseña de aplicación"},
            {"^account (.*?): the stored app password cannot be read.*$", "cuenta $1: no se puede leer la contraseña guardada; escríbela otra vez"},
            {"^rule (.*?): its account is missing$", "regla $1: su cuenta no existe"},
            {"^rule (.*?): start date is after the end date$", "regla $1: la fecha de inicio es posterior a la de fin"},
            {"^rule (.*?): no kind of file selected$", "regla $1: no hay ningún tipo de archivo marcado"},
            {"^rule (.*?): (start|end) date must look like (.*)$", "regla $1: la fecha debe tener la forma $3"},
            {"^rule (.*?): unknown \\{token\\} in the folder \\(allowed: (.*)\\)$", "regla $1: pieza desconocida en la carpeta (válidas: $2)"},
            {"^an upload is already running$", "ya hay una subida en marcha"},
            {"^still reading the card$", "todavía está leyendo la tarjeta"},
            {"^no memory card$", "no hay tarjeta"},
            {"^nothing to upload$", "no hay nada que subir"},
            {"^no upload is running$", "no hay ninguna subida en marcha"},
            {"^battery at (\\d+) %: charge the camera first$", "batería al $1 %: carga la cámara primero"},
            {"^Nextcloud refused the user or app password$", "Nextcloud rechaza el usuario o la contraseña de aplicación"},
            {"^the camera is not on Wi-Fi$", "la cámara no está conectada al Wi-Fi"},
            {"^(\\d+) files locked in Nextcloud: next upload$", "$1 archivos bloqueados en Nextcloud: se reintentarán en la próxima subida"},
            {"^Speed test done: see NCSYNC/SPEED.TXT$", "✓ Prueba terminada: ver NCSYNC/SPEED.TXT"},
            {"^Speed test interrupted: (.*)$", "✗ Prueba interrumpida: $1"},
            {"^Wi-Fi lost: not back within (\\d+) s$", "Se perdió el Wi-Fi: no volvió en $1 s"},
    };
    private static Pattern[] patterns;

    private Msg() {
    }

    static String local(String text) {
        if (text == null || !"es".equals(Locale.getDefault().getLanguage()))
            return text;
        synchronized (Msg.class) {
            if (patterns == null) {
                patterns = new Pattern[ES.length];
                for (int i = 0; i < ES.length; i++)
                    patterns[i] = Pattern.compile(ES[i][0]);
            }
        }
        for (int i = 0; i < ES.length; i++) {
            Matcher m = patterns[i].matcher(text);
            if (m.matches())
                return m.replaceFirst(ES[i][1]);
        }
        return text;
    }
}
