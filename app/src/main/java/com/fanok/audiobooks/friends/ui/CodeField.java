package com.fanok.audiobooks.friends.ui;

import android.text.Editable;
import android.text.Selection;
import android.text.TextWatcher;
import android.widget.EditText;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The add code as it is typed: capitals, its eight letters and digits as {@code XXXX-XXXX}, whatever case, spaces or
 * dashes came in; reading O as 0 and the like is the network's ({@code AddCode.parse}). A name and code pasted together
 * ("Алиса K3F9-T7QA", what «Скопировать» gives) go to the two fields.
 */
final class CodeField implements TextWatcher {

    private static final int LENGTH = 8, HALF = 4;
    /** «Имя КОД» as copied: the code written with its dash, after a space. */
    private static final Pattern PASTED = Pattern.compile("^\\s*(\\S.*?)\\s+([\\p{L}\\p{Nd}]{4}-[\\p{L}\\p{Nd}]{4})\\s*$");

    private final EditText name;

    /** Formats the field it is added to; a paste with a name in front fills {@code name} with it. */
    CodeField(@NonNull EditText name) {
        this.name = name;
    }

    /** Pure: {@code raw} as the field shows it: at most eight letters and digits, in capitals, a dash after four. */
    @NonNull
    static String format(@NonNull CharSequence raw) {
        StringBuilder code = new StringBuilder(LENGTH + 1);
        int n = 0;
        for (int i = 0; i < raw.length() && n < LENGTH; i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                code.append(n++ == HALF ? "-" : "").append(Character.toUpperCase(c));
            }
        }
        return code.toString();
    }

    /** Pure: where a cursor at {@code at} in {@code raw} is in {@link #format}{@code (raw)}: after as many characters. */
    static int cursor(@NonNull CharSequence raw, int at) {
        int n = 0;
        for (int i = 0; i < Math.min(at, raw.length()); i++) {
            n += Character.isLetterOrDigit(raw.charAt(i)) ? 1 : 0;
        }
        n = Math.min(n, LENGTH);
        return n > HALF ? n + 1 : n;
    }

    /** Pure: a name and a code pasted together ("Алиса K3F9-T7QA") as {name, code}; null for anything else. */
    @Nullable
    static String[] split(@NonNull CharSequence text) {
        Matcher m = PASTED.matcher(text);
        return m.matches() ? new String[] {m.group(1), m.group(2)} : null;
    }

    /** The name field: a name and code pasted there go to both fields. */
    static void splitInto(@NonNull EditText name, @NonNull EditText code) {
        name.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String[] both = split(s);
                if (both != null) {
                    s.replace(0, s.length(), both[0]);
                    code.setText(both[1]);
                }
            }
        });
    }

    @Override
    public void beforeTextChanged(CharSequence s, int start, int count, int after) {
    }

    @Override
    public void onTextChanged(CharSequence s, int start, int before, int count) {
    }

    @Override
    public void afterTextChanged(Editable s) {
        String[] both = split(s);
        if (both != null && name.length() == 0) {
            name.setText(both[0]);
            s.replace(0, s.length(), both[1]); // formatted when this comes back
            return;
        }
        String code = format(s);
        if (!code.contentEquals(s)) {
            int end = Selection.getSelectionEnd(s);
            int at = cursor(s, end < 0 ? s.length() : end);
            s.replace(0, s.length(), code);
            Selection.setSelection(s, Math.min(at, s.length()));
        }
    }
}
