package me.ghui.v2er.module.settings;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import me.ghui.v2er.R;
import me.ghui.v2er.network.NetworkConfig;
import me.ghui.v2er.network.NetworkConfigStore;

public class NetworkSettingsFragment extends Fragment {
    private CheckBox mProxyEnabled;
    private Spinner mProxyType;
    private EditText mProxyHost;
    private EditText mProxyPort;
    private EditText mMirror;
    private EditText mDoh;

    public static NetworkSettingsFragment newInstance() {
        return new NetworkSettingsFragment();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        Context context = requireContext();
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(context, 20);
        content.setPadding(padding, padding, padding, padding);
        content.setBackgroundColor(themedColor(context, android.R.attr.colorBackground));

        mProxyEnabled = new CheckBox(context);
        mProxyEnabled.setText(R.string.network_proxy_enabled);
        content.addView(mProxyEnabled);

        content.addView(label(context, context.getString(R.string.network_proxy_type)));
        mProxyType = new Spinner(context);
        ArrayAdapter<String> types = new ArrayAdapter<>(context,
                android.R.layout.simple_spinner_item,
                new String[]{"HTTP", "SOCKS5"});
        types.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mProxyType.setAdapter(types);
        content.addView(mProxyType);

        mProxyHost = input(context, context.getString(R.string.network_proxy_host_hint),
                InputType.TYPE_CLASS_TEXT);
        content.addView(mProxyHost);
        mProxyPort = input(context, context.getString(R.string.network_proxy_port_hint),
                InputType.TYPE_CLASS_NUMBER);
        content.addView(mProxyPort);
        mMirror = input(context, context.getString(R.string.network_mirror_hint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        content.addView(mMirror);
        mDoh = input(context, context.getString(R.string.network_doh_hint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        content.addView(mDoh);

        TextView warning = new TextView(context);
        warning.setText(R.string.network_exit_warning);
        warning.setTextSize(12);
        warning.setTextColor(themedColor(context, android.R.attr.textColorSecondary));
        warning.setPadding(0, dp(context, 8), 0, dp(context, 12));
        content.addView(warning);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button reset = new Button(context);
        reset.setText(R.string.network_reset_defaults);
        reset.setOnClickListener(view -> resetToDefaults());
        actions.addView(reset);
        Button save = new Button(context);
        save.setText(R.string.network_save);
        save.setOnClickListener(view -> save());
        actions.addView(save);
        content.addView(actions);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setBackgroundColor(themedColor(context, android.R.attr.colorBackground));
        scrollView.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        bind(NetworkConfigStore.get());
        return scrollView;
    }

    private void bind(NetworkConfig current) {
        mProxyEnabled.setChecked(current.proxyEnabled);
        mProxyType.setSelection(current.proxyType == NetworkConfig.ProxyType.SOCKS5 ? 1 : 0);
        mProxyHost.setText(current.proxyHost);
        mProxyPort.setText(current.proxyPort > 0
                ? String.valueOf(current.proxyPort) : "");
        mMirror.setText(current.mirrorOrigin);
        mDoh.setText(current.dohUrl);
    }

    private void save() {
        int port = 0;
        String portText = mProxyPort.getText().toString().trim();
        if (!portText.isEmpty()) {
            try {
                port = Integer.parseInt(portText);
            } catch (NumberFormatException error) {
                mProxyPort.setError(getString(R.string.network_port_invalid));
                return;
            }
        }
        NetworkConfig.ProxyType type = mProxyType.getSelectedItemPosition() == 1
                ? NetworkConfig.ProxyType.SOCKS5 : NetworkConfig.ProxyType.HTTP;
        boolean enabled = mProxyEnabled.isChecked();
        String host = mProxyHost.getText().toString().trim();
        String mirror = mMirror.getText().toString().trim();
        String doh = mDoh.getText().toString().trim();
        String error = NetworkConfig.validate(enabled, type, host, port, mirror, doh);
        if (error != null) {
            Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show();
            return;
        }
        NetworkConfigStore.save(requireContext(),
                new NetworkConfig(enabled, type, host, port, mirror, doh));
        bind(NetworkConfigStore.get());
        Toast.makeText(requireContext(), R.string.network_saved, Toast.LENGTH_SHORT).show();
    }

    private void resetToDefaults() {
        NetworkConfigStore.save(requireContext(), NetworkConfig.defaults());
        bind(NetworkConfigStore.get());
        Toast.makeText(requireContext(), R.string.network_reset_done, Toast.LENGTH_SHORT).show();
    }

    private static EditText input(Context context, String hint, int inputType) {
        EditText input = new EditText(context);
        input.setHint(hint);
        input.setInputType(inputType);
        input.setSingleLine(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 8);
        input.setLayoutParams(params);
        return input;
    }

    private static TextView label(Context context, String text) {
        TextView label = new TextView(context);
        label.setText(text);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 8);
        label.setLayoutParams(params);
        return label;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int themedColor(Context context, int attribute) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(attribute, value, true);
        return value.resourceId != 0
                ? ContextCompat.getColor(context, value.resourceId) : value.data;
    }
}
