package dev.notune.transcribe;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Emoji list for the keyboard's emoji panel, read from Unicode's official
 * emoji-test.txt (assets/emoji/emoji-test.txt, Unicode 18.0). Only
 * "fully-qualified" base emoji are kept: the "Component" group (hair parts,
 * skin-tone swatches) and skin-tone variants are left out.
 */
final class EmojiCatalog {
    private static final String ASSET = "emoji/emoji-test.txt";
    private static final String GROUP_PREFIX = "# group: ";
    private static final String SKIPPED_GROUP = "Component";

    /** One row of the panel: a category header, or one emoji. */
    static final class Row {
        final boolean header;
        final String text;

        Row(boolean header, String text) {
            this.header = header;
            this.text = text;
        }
    }

    private EmojiCatalog() {
    }

    static List<Row> load(Context context) throws IOException {
        List<Row> rows = new ArrayList<>();
        boolean inKeptGroup = false;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open(ASSET), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith(GROUP_PREFIX)) {
                    String group = line.substring(GROUP_PREFIX.length()).trim();
                    inKeptGroup = !SKIPPED_GROUP.equals(group);
                    if (inKeptGroup) rows.add(new Row(true, group));
                    continue;
                }
                // Data lines look like: "1F600 ; fully-qualified # 😀 E1.0 grinning face"
                if (!inKeptGroup || line.isEmpty() || line.charAt(0) == '#') continue;
                int semi = line.indexOf(';');
                int hash = line.indexOf('#');
                if (semi < 0 || hash < semi) continue;
                if (!"fully-qualified".equals(line.substring(semi + 1, hash).trim())) continue;
                String emoji = toEmoji(line.substring(0, semi).trim());
                if (emoji != null) rows.add(new Row(false, emoji));
            }
        }
        return rows;
    }

    /** Turns "1F468 200D 1F469" into the string; null for skin-tone variants. */
    private static String toEmoji(String hexCodePoints) {
        StringBuilder sb = new StringBuilder();
        for (String hex : hexCodePoints.split("\\s+")) {
            int codePoint = Integer.parseInt(hex, 16);
            if (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF) return null;
            sb.appendCodePoint(codePoint);
        }
        return sb.toString();
    }
}
