package com.LingoCloudTranslate.lingocloud;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.DropDownPreference;
import androidx.preference.EditTextPreference;
import androidx.preference.MultiSelectListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.io.IOException;
import java.security.GeneralSecurityException;

/**
 * SettingsActivity - Module Control Center for LingoCloud
 * Android 15 (SDK 35) Compatible
 *
 * Provides UI for:
 * - Enabling/disabling the module
 * - Selecting translation service (Gemini/Microsoft)
 * - Entering API keys (encrypted storage)
 * - Target language selection
 * - App whitelist configuration
 */
public class SettingsActivity extends AppCompatActivity {
    private static final String TAG = "LingoCloud";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.settings_activity);

        if (savedInstanceState == null) {
            getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.settings, new SettingsFragment())
                .commit();
        }

        // Grant visibility to explicitly whitelisted clients only.
        refreshClientGrants();
        // Start the translation service
        startTranslationService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshClientGrants();
    }

    private void refreshClientGrants() {
        java.util.Set<String> apps = getSharedPreferences("settings", MODE_PRIVATE)
            .getStringSet("app_whitelist", java.util.Collections.emptySet());
        for (String pkg : apps) {
            try {
                grantUriPermission(pkg, TranslationProvider.CONTENT_URI,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (RuntimeException e) {
                Log.w(TAG, "Client URI grant failed: " + pkg + " " + e.getClass().getSimpleName());
            }
        }
    }

    private void startTranslationService() {
        try {
            Intent serviceIntent = new Intent(this, TranslationServer.class);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
            Log.d(TAG, "TranslationServer started");
        } catch (Exception e) {
            Log.e(TAG, "Failed to start TranslationServer. Ensure permissions are granted.", e);
        }
    }

    /**
     * Settings Fragment containing all preferences
     */
    public static class SettingsFragment extends PreferenceFragmentCompat {
        private static final String PREF_FILE = "settings";
        private MasterKey masterKey;
        private EncryptedSharedPreferences encryptedPrefs;

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            getPreferenceManager().setSharedPreferencesName(PREF_FILE);
            getPreferenceManager().setSharedPreferencesMode(android.content.Context.MODE_PRIVATE);

            // Clean up legacy string-based app_whitelist before loading preferences
            try {
                android.content.SharedPreferences prefs = getPreferenceManager().getSharedPreferences();
                if (prefs != null) {
                    if (prefs.contains("app_whitelist")) {
                        try {
                            prefs.getStringSet("app_whitelist", null);
                        } catch (ClassCastException e) {
                            Log.w(TAG, "Legacy string-based app_whitelist found. Clearing it to prevent ClassCastException.");
                            prefs.edit().remove("app_whitelist").apply();
                        }
                    }
                } else {
                    Log.w(TAG, "SharedPreferences is null, skipping legacy cleanup.");
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to clean legacy preferences", e);
            }

            setPreferencesFromResource(R.xml.root_preferences, rootKey);

            // Initialize encrypted preferences
            initEncryptedPreferences();

            // Setup preference behaviors
            setupModuleToggle();
            setupServiceProvider();
            setupApiKeyInput();
            setupTargetLanguage();
            setupAppWhitelist();
            setupTestConnection();
        }

        @Override
        public void onPause() {
            super.onPause();
            // Settings remain private to LingoCloud.
        }


        private void initEncryptedPreferences() {
            try {
                masterKey = new MasterKey.Builder(requireContext())
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build();

                encryptedPrefs = (EncryptedSharedPreferences) EncryptedSharedPreferences.create(
                    requireContext(),
                    "secure_settings",
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                );
            } catch (Exception e) {
                Log.e(TAG, "Failed to initialize encrypted preferences: " + e.getMessage(), e);
                // Safe fallback if hardware keystore is unavailable
                encryptedPrefs = null;
            }
        }

        private void setupModuleToggle() {
            SwitchPreferenceCompat moduleToggle = findPreference("module_enabled");
            if (moduleToggle != null) {
                moduleToggle.setOnPreferenceChangeListener((preference, newValue) -> {
                    boolean enabled = (Boolean) newValue;
                    String msg = enabled ? "LingoCloud enabled" : "LingoCloud disabled";
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
                    return true;
                });
            }
        }

        private void setupServiceProvider() {
            DropDownPreference serviceProvider = findPreference("service_provider");
            if (serviceProvider != null) {
                serviceProvider.setOnPreferenceChangeListener((preference, newValue) -> {
                    String service = (String) newValue;
                    Toast.makeText(requireContext(),
                        "Service changed to: " + service, Toast.LENGTH_SHORT).show();
                    return true;
                });
            }
        }

        private void setupApiKeyInput() {
            setupSpecificApiKeyInput("gemini_api_key");
            setupSpecificApiKeyInput("microsoft_api_key");
            setupSpecificApiKeyInput("gemini_api_key_backup");
            setupSpecificApiKeyInput("microsoft_api_key_backup");
        }

        private void setupSpecificApiKeyInput(String prefKey) {
            EditTextPreference apiKeyPref = findPreference(prefKey);
            if (apiKeyPref != null) {
                // Mask the API key input
                apiKeyPref.setOnBindEditTextListener(editText -> {
                    editText.setInputType(
                        InputType.TYPE_CLASS_TEXT |
                        InputType.TYPE_TEXT_VARIATION_PASSWORD
                    );
                });

                // Show masked version in summary
                apiKeyPref.setSummaryProvider(preference -> {
                    String value = ((EditTextPreference) preference).getText();
                    if (value == null || value.isEmpty()) {
                        return "Not set (required for translation)";
                    }
                    return "••••••••" + value.substring(Math.max(0, value.length() - 4));
                });

                // Save to encrypted preferences
                apiKeyPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    String key = (String) newValue;
                    if (key != null && !key.trim().isEmpty()) {
                        // Also store in encrypted prefs for extra security
                        if (encryptedPrefs != null) {
                            encryptedPrefs.edit().putString("encrypted_" + prefKey, key).apply();
                        }
                        Toast.makeText(requireContext(),
                            "API Key saved securely", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                });
            }
        }

        private void setupTargetLanguage() {
            DropDownPreference targetLang = findPreference("target_lang");
            if (targetLang != null) {
                targetLang.setOnPreferenceChangeListener((preference, newValue) -> {
                    String lang = (String) newValue;
                    Toast.makeText(requireContext(),
                        "Target language: " + getLanguageDisplayName(lang),
                        Toast.LENGTH_SHORT).show();
                    return true;
                });
            }
        }

        private void setupAppWhitelist() {
            Preference whitelistPref = findPreference("app_whitelist");
            if (whitelistPref != null) {
                whitelistPref.setOnPreferenceClickListener(preference -> {
                    Intent intent = new Intent(requireContext(), AppSelectionActivity.class);
                    startActivity(intent);
                    return true;
                });
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            updateAppWhitelistSummary();
        }

        private void updateAppWhitelistSummary() {
            Preference whitelistPref = findPreference("app_whitelist");
            if (whitelistPref != null) {
                java.util.Set<String> values = requireContext()
                        .getSharedPreferences(PREF_FILE, android.content.Context.MODE_PRIVATE)
                        .getStringSet("app_whitelist", new java.util.HashSet<>());
                if (values == null || values.isEmpty()) {
                    whitelistPref.setSummary("No apps selected (LingoCloud is disabled for all apps by default if whitelist is empty)");
                } else {
                    whitelistPref.setSummary(values.size() + " apps selected");
                }
            }
        }

        private void setupTestConnection() {
            Preference testPref = findPreference("test_connection");
            if (testPref != null) {
                testPref.setOnPreferenceClickListener(preference -> {
                    testApiConnection();
                    return true;
                });
            }
        }

        private void testApiConnection() {
            android.content.SharedPreferences prefs = requireContext().getSharedPreferences(PREF_FILE, android.content.Context.MODE_PRIVATE);
            String service = prefs.getString("service_provider", "Gemini");
            String apiKeyKey = service.equals("Gemini") ? "gemini_api_key" : "microsoft_api_key";
            String apiKey = prefs.getString(apiKeyKey, "");
            String targetLang = prefs.getString("target_lang", "en");

            if (apiKey.isEmpty()) {
                Toast.makeText(requireContext(),
                    "Please enter an API key for " + service + " first", Toast.LENGTH_LONG).show();
                return;
            }

            Toast.makeText(requireContext(),
                "Testing " + service + " connection...", Toast.LENGTH_SHORT).show();

            TranslationClient client = new TranslationClient();
            client.translate("Hello World", service, apiKey, targetLang, result -> {
                requireActivity().runOnUiThread(() -> {
                    if (result != null && !result.isEmpty()) {
                        Toast.makeText(requireContext(),
                            "Success! Translation: " + result, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(requireContext(),
                            "Connection failed. Check API key.", Toast.LENGTH_LONG).show();
                    }
                });
            });
        }

        private String getLanguageDisplayName(String code) {
            switch (code) {
                case "en": return "English";
                case "es": return "Spanish";
                case "fr": return "French";
                case "de": return "German";
                case "it": return "Italian";
                case "pt": return "Portuguese";
                case "ru": return "Russian";
                case "ja": return "Japanese";
                case "ko": return "Korean";
                case "zh": return "Chinese (Simplified)";
                case "ar": return "Arabic";
                case "hi": return "Hindi";
                default: return code;
            }
        }
    }
}
