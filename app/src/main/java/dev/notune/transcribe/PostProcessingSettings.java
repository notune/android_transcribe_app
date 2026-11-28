package dev.notune.transcribe;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * User settings for the optional text post-processing.
 *
 * <p>The API key is not stored here: it goes through {@link SecretStore}.
 * Defaults are deliberately empty (no server, no model, no key); the app must
 * never ship someone else's infrastructure.
 */
final class PostProcessingSettings {

    static final String ASSET_PROMPT = "post_processing_prompt.txt";
    static final int DEFAULT_TIMEOUT_MS = 20_000;

    static final String STYLE_NEUTRAL = "neutral";
    static final String STYLE_POLITE = "polite";
    static final String STYLE_IRONIC = "ironic";
    static final String STYLE_HUMOROUS = "humorous";
    static final String STYLE_CUSTOM = "custom";

    private static final String PREFS = "post_processing";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_ENDPOINT = "endpoint";
    private static final String KEY_MODEL = "model";
    private static final String KEY_PROMPT = "prompt";
    private static final String KEY_STYLE = "style";

    private static volatile String cachedDefaultPrompt;

    private PostProcessingSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    static String getEndpoint(Context context) {
        return prefs(context).getString(KEY_ENDPOINT, "").trim();
    }

    static void setEndpoint(Context context, String endpoint) {
        prefs(context).edit().putString(KEY_ENDPOINT, endpoint == null ? "" : endpoint.trim()).apply();
    }

    static String getModel(Context context) {
        return prefs(context).getString(KEY_MODEL, "").trim();
    }

    static void setModel(Context context, String model) {
        prefs(context).edit().putString(KEY_MODEL, model == null ? "" : model.trim()).apply();
    }

    static String getApiKey(Context context) {
        return SecretStore.get(context);
    }

    static final int KEY_SAVED = 0;
    static final int KEY_INVALID = 1;
    static final int KEY_STORE_FAILED = 2;

    /**
     * Stores the key. The raw value is validated before trimming: a key with
     * a control character anywhere (also at the edges, which {@link String#trim()}
     * would silently remove) is rejected instead of being quietly altered.
     * An empty or blank value clears the stored key.
     */
    static int setApiKey(Context context, String apiKey) {
        String raw = apiKey == null ? "" : apiKey;
        if (!PostProcessingLogic.isValidHeaderValue(raw)) {
            return KEY_INVALID;
        }
        return SecretStore.put(context, raw.trim()) ? KEY_SAVED : KEY_STORE_FAILED;
    }

    static boolean hasApiKey(Context context) {
        String key = getApiKey(context);
        return key != null && !key.isEmpty();
    }

    /** The stored instruction, or the bundled Handy-derived default. */
    static String getBasePrompt(Context context) {
        String stored = prefs(context).getString(KEY_PROMPT, null);
        return (stored != null && !stored.trim().isEmpty())
                ? stored
                : defaultPrompt(context);
    }

    /**
     * The instruction sent with the request: the style line plus the base
     * instruction. The editor must use {@link #getBasePrompt} so saving it
     * never bakes the current style into the stored base.
     */
    static String getPrompt(Context context) {
        String base = getBasePrompt(context);
        String style = styleInstruction(context);
        return style.isEmpty() ? base : style + "\n\n" + base;
    }

    /** neutral, polite, ironic, humorous or custom. */
    static String getStyle(Context context) {
        String value = prefs(context).getString(KEY_STYLE, STYLE_NEUTRAL);
        if (STYLE_POLITE.equals(value) || STYLE_IRONIC.equals(value)
                || STYLE_HUMOROUS.equals(value) || STYLE_CUSTOM.equals(value)) {
            return value;
        }
        return STYLE_NEUTRAL;
    }

    static void setStyle(Context context, String style) {
        String value = style == null ? STYLE_NEUTRAL : style;
        prefs(context).edit().putString(KEY_STYLE, value).apply();
    }

    /**
     * A short tone instruction prepended to the base prompt. The base prompt
     * says to keep the speaker's tone, so every non-neutral style has to say
     * explicitly that this instruction wins. A custom variant lives in the
     * stored prompt instead.
     */
    static String styleInstruction(Context context) {
        switch (getStyle(context)) {
            case STYLE_POLITE:
                return "Стиль ответа: вежливо. Обращайся к собеседнику на «вы», "
                        + "смягчай прямые приказы и резкие формулировки, сохраняя смысл, "
                        + "факты, числа, имена, отрицания, сомнения и команды. Не добавляй "
                        + "вежливых вступлений и благодарностей, которых не было. Это "
                        + "указание важнее общего правила сохранять исходный тон.";
            case STYLE_IRONIC:
                return "Стиль ответа: иронично. Передай тот же смысл с лёгкой иронией "
                        + "и насмешливой подачей, не добавляя фактов и не превращая текст "
                        + "в издёвку или оскорбление. Сохрани отрицания, числа, имена и "
                        + "команды. Это указание важнее общего правила сохранять исходный тон.";
            case STYLE_HUMOROUS:
                return "Стиль ответа: с юмором. Передай тот же смысл шутливо, можно с "
                        + "уместной иронией и одним эмодзи, если он передаёт уже выраженную "
                        + "эмоцию. Не добавляй новых фактов, не меняй отрицания, числа, имена "
                        + "и команды, не превращай деловой текст в неуместную шутку. Это "
                        + "указание важнее общего правила сохранять исходный тон.";
            default:
                return "";
        }
    }

    static void setPrompt(Context context, String prompt) {
        prefs(context).edit().putString(KEY_PROMPT, prompt == null ? "" : prompt).apply();
    }

    static void resetPrompt(Context context) {
        prefs(context).edit().remove(KEY_PROMPT).apply();
    }

    static boolean isPromptCustomised(Context context) {
        String stored = prefs(context).getString(KEY_PROMPT, null);
        return stored != null && !stored.trim().isEmpty();
    }

    static String defaultPrompt(Context context) {
        if (cachedDefaultPrompt != null) return cachedDefaultPrompt;
        try (InputStream in = context.getAssets().open(ASSET_PROMPT);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            cachedDefaultPrompt = new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            cachedDefaultPrompt = PostProcessingLogic.PLACEHOLDER;
        }
        return cachedDefaultPrompt;
    }

    /**
     * Post-processing needs an endpoint and a model. A key is optional because
     * local servers often do not use one.
     */
    static boolean isConfigured(Context context) {
        return !getEndpoint(context).isEmpty() && !getModel(context).isEmpty();
    }

    static int getTimeoutMs(Context context) {
        return DEFAULT_TIMEOUT_MS;
    }
}
