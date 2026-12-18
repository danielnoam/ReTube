package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.newtube.mobile.summary.AiService;
import com.newtube.mobile.summary.SummaryCache;
import com.newtube.mobile.summary.SummaryException;
import com.newtube.mobile.summary.SummaryPrefs;
import com.newtube.mobile.summary.SummaryResult;
import com.newtube.mobile.summary.SummarySheet;
import com.newtube.mobile.summary.Summarizer;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.reactivex.rxjava3.disposables.Disposable;

/**
 * Settings › Features › AI summary: summaries made from a video's captions by an AI service, under
 * the person's own API key. Off until switched on; the key decides the service unless one is
 * picked, and a key saved here is checked at once with a tiny request.
 */
final class SummaryPage {
    private static final String GET_KEY_URL = "https://aistudio.google.com/apikey";
    /** The summary languages offered besides the app's, each shown in its own name. */
    private static final String[] LANGUAGES = {"ar", "de", "en", "es", "fr", "he", "hi", "id", "it", "ja", "ko",
            "nl", "pl", "pt", "ru", "sv", "th", "tr", "uk", "vi", "zh"};

    @Nullable private static Disposable sCheck;

    private SummaryPage() {
    }

    /** The Features row's summary: off, or on with the service that will be used. */
    static CharSequence rootSummary(Context context) {
        if (!SummaryPrefs.isEnabled(context)) {
            return context.getString(R.string.mobile_settings_ai_summary_off);
        }
        AiService service = SummaryPrefs.getService(context);
        if (SummaryPrefs.getApiKey(context).isEmpty() || service == null) {
            return context.getString(R.string.mobile_settings_ai_summary_on_no_key);
        }
        return context.getString(R.string.mobile_settings_ai_summary_on, Summarizer.serviceName(context, service));
    }

    static SettingsPages.Page build(Context context) {
        List<SettingsRow> rows = new ArrayList<>();

        rows.add(SettingsRow.toggle(context.getString(R.string.mobile_settings_ai_summary_enable),
                context.getString(R.string.mobile_settings_ai_summary_enable_summary),
                () -> SummaryPrefs.isEnabled(context),
                on -> SummaryPrefs.setEnabled(context, on)));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_ai_summary_group_service)));
        rows.add(SettingsRow.action(0, context.getString(R.string.mobile_settings_ai_summary_key),
                () -> maskedKey(context), SummaryPage::editKey));

        String auto = SummaryPrefs.SERVICE_AUTO;
        SettingsRow.Choice<String> services = SettingsRow.<String>choice(context.getString(R.string.mobile_settings_ai_summary_service))
                .option(context.getString(R.string.mobile_settings_ai_summary_service_auto), auto);
        for (AiService service : AiService.values()) {
            services.option(Summarizer.serviceName(context, service), service.id);
        }
        rows.add(services.summary(serviceSummary(context))
                .bind(() -> SummaryPrefs.getServiceId(context), id -> SummaryPrefs.setServiceId(context, id)));

        rows.add(SettingsRow.action(0, context.getString(R.string.mobile_settings_ai_summary_address),
                () -> {
                    String url = SummaryPrefs.getBaseUrlSetting(context);
                    return url.isEmpty() ? context.getString(R.string.mobile_settings_ai_summary_address_none) : url;
                }, SummaryPage::editAddress)
                .enabledWhen(() -> SummaryPrefs.getService(context) == AiService.CUSTOM));

        rows.add(SettingsRow.action(0, context.getString(R.string.mobile_settings_ai_summary_model),
                () -> modelSummary(context), SummaryPage::editModel));

        rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_ai_summary_check),
                context.getString(R.string.mobile_settings_ai_summary_check_summary),
                page -> check(page.requireContext()))
                .enabledWhen(() -> !SummaryPrefs.getApiKey(context).isEmpty()));

        rows.add(SettingsRow.header(context.getString(R.string.mobile_settings_ai_summary_group_summaries)));
        SettingsRow.Choice<String> languages = SettingsRow.<String>choice(context.getString(R.string.mobile_settings_ai_summary_language))
                .option(context.getString(R.string.mobile_settings_ai_summary_language_app,
                        ownName(Summarizer.appLocale(context))), SummaryPrefs.LANGUAGE_APP);
        for (String tag : LANGUAGES) {
            languages.option(ownName(Locale.forLanguageTag(tag)), tag);
        }
        rows.add(languages.bind(() -> SummaryPrefs.getLanguage(context), tag -> SummaryPrefs.setLanguage(context, tag)));

        rows.add(SettingsRow.action(0, context.getString(R.string.mobile_settings_ai_summary_clear),
                () -> {
                    int count = SummaryCache.count(context);
                    return count == 0 ? context.getString(R.string.mobile_settings_ai_summary_clear_none)
                            : context.getString(R.string.mobile_settings_ai_summary_clear_count, count,
                            Formatter.formatShortFileSize(context, SummaryCache.sizeBytes(context)));
                },
                page -> AppPages.confirm(page, R.string.mobile_settings_ai_summary_clear_confirm,
                        R.string.mobile_settings_ai_summary_clear_body, R.string.mobile_settings_clear, () -> {
                            SummaryCache.clear(context);
                            MobileSnackbar.show(context, R.string.mobile_settings_cleared);
                            page.rebuild();
                        }))
                .enabledWhen(() -> SummaryCache.count(context) > 0)
                .destructive());

        rows.add(SettingsRow.note(context.getString(R.string.mobile_settings_ai_summary_note)));
        rows.add(SettingsRow.action(context.getString(R.string.mobile_settings_ai_summary_get_key),
                context.getString(R.string.mobile_settings_ai_summary_get_key_summary),
                page -> Utils.openLinkExt(page.requireContext(), GET_KEY_URL)));

        return new SettingsPages.Page(context.getString(R.string.mobile_settings_ai_summary), rows);
    }

    /** Enough of the key to tell which one it is, never the whole of it. */
    private static CharSequence maskedKey(Context context) {
        String key = SummaryPrefs.getApiKey(context);
        if (key.isEmpty()) {
            return context.getString(R.string.mobile_settings_ai_summary_key_none);
        }
        return key.length() > 12 ? key.substring(0, 4) + "••••••••" + key.substring(key.length() - 4) : "••••••••";
    }

    private static CharSequence serviceSummary(Context context) {
        AiService picked = AiService.fromId(SummaryPrefs.getServiceId(context));
        if (picked != null) {
            return Summarizer.serviceName(context, picked);
        }
        AiService detected = AiService.detect(SummaryPrefs.getApiKey(context));
        if (detected != null) {
            return context.getString(R.string.mobile_settings_ai_summary_service_auto_detected,
                    Summarizer.serviceName(context, detected));
        }
        return SummaryPrefs.getApiKey(context).isEmpty() ? context.getString(R.string.mobile_settings_ai_summary_service_auto)
                : context.getString(R.string.mobile_settings_ai_summary_service_auto_unknown);
    }

    private static CharSequence modelSummary(Context context) {
        String model = SummaryPrefs.getModelSetting(context);
        if (!model.isEmpty()) {
            return model;
        }
        AiService service = SummaryPrefs.getService(context);
        if (service == null || service.defaultModel.isEmpty()) {
            return context.getString(R.string.mobile_settings_ai_summary_model_none);
        }
        return context.getString(R.string.mobile_settings_ai_summary_model_default, service.defaultModel);
    }

    private static void editKey(@NonNull SettingsPageFragment page) {
        Context context = page.requireContext();
        textDialog(page, R.string.mobile_settings_ai_summary_key, R.string.mobile_settings_ai_summary_key_hint,
                SummaryPrefs.getApiKey(context),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, true,
                SummaryPrefs.getApiKey(context).isEmpty() ? 0 : R.string.mobile_settings_ai_summary_key_remove,
                key -> {
                    SummaryPrefs.setApiKey(context, key);
                    page.rebuild();
                    if (!SummaryPrefs.getApiKey(context).isEmpty()) {
                        check(context);
                    }
                });
    }

    private static void editAddress(@NonNull SettingsPageFragment page) {
        Context context = page.requireContext();
        textDialog(page, R.string.mobile_settings_ai_summary_address, R.string.mobile_settings_ai_summary_address_hint,
                SummaryPrefs.getBaseUrlSetting(context), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                false, 0, url -> {
                    String value = url.trim();
                    while (value.endsWith("/")) {
                        value = value.substring(0, value.length() - 1);
                    }
                    if (!value.isEmpty() && !value.startsWith("https://")) {
                        MobileSnackbar.show(context, R.string.mobile_settings_ai_summary_address_https);
                        return;
                    }
                    SummaryPrefs.setBaseUrl(context, value);
                    page.rebuild();
                });
    }

    private static void editModel(@NonNull SettingsPageFragment page) {
        Context context = page.requireContext();
        textDialog(page, R.string.mobile_settings_ai_summary_model, R.string.mobile_settings_ai_summary_model_hint,
                SummaryPrefs.getModelSetting(context),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false,
                SummaryPrefs.getModelSetting(context).isEmpty() ? 0 : R.string.mobile_settings_ai_summary_model_reset,
                model -> {
                    SummaryPrefs.setModel(context, model);
                    page.rebuild();
                });
    }

    /**
     * One text field in the cast-code dialog's style. OK saves what was typed; {@code clearRes},
     * when set, adds a button that saves an empty value (remove the key, back to the default).
     */
    private static void textDialog(@NonNull SettingsPageFragment page, int titleRes, int hintRes, String value,
                                   int inputType, boolean secret, int clearRes, @NonNull Consumer<String> onSave) {
        Context context = page.requireContext();
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_mobile_summary_text, null);
        TextInputLayout layout = view.findViewById(R.id.summary_text_layout);
        TextInputEditText field = view.findViewById(R.id.summary_text);
        layout.setHint(context.getString(hintRes));
        field.setInputType(inputType);
        if (secret) {
            layout.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        }
        field.setText(value);
        field.setSelection(field.length());

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context, R.style.MobileCastCodeDialog)
                .setTitle(titleRes)
                .setView(view)
                .setPositiveButton(android.R.string.ok, (dialog, which) ->
                        onSave.accept(field.getText() != null ? field.getText().toString().trim() : ""))
                .setNegativeButton(android.R.string.cancel, null);
        if (clearRes != 0) {
            builder.setNeutralButton(clearRes, (dialog, which) -> onSave.accept(""));
        }
        page.showDialog(builder.show());
        field.requestFocus();
    }

    /** Sends the tiny check request and says how it went. */
    private static void check(Context context) {
        if (sCheck != null) {
            sCheck.dispose();
        }
        Context app = context.getApplicationContext();
        MobileSnackbar.show(app, R.string.mobile_settings_ai_summary_checking);
        sCheck = Summarizer.checkKey(app, new Summarizer.Callback() {
            @Override
            public void onSummary(SummaryResult result) {
                MobileSnackbar.show(app, app.getString(R.string.mobile_settings_ai_summary_check_ok, result.madeBy), null, null);
            }

            @Override
            public void onError(SummaryException error) {
                MobileSnackbar.show(app, SummarySheet.message(app, error), null, null);
            }
        });
    }

    /** "Español", "Deutsch": a language in its own name, capitalised. */
    private static String ownName(Locale locale) {
        String name = locale.getDisplayLanguage(locale);
        if (name.isEmpty()) {
            return locale.toLanguageTag();
        }
        return name.substring(0, 1).toUpperCase(locale) + name.substring(1);
    }
}
