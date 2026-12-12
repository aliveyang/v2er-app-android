package me.ghui.v2er.module.settings;

import android.os.Bundle;
import androidx.annotation.StringRes;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import android.view.View;

import me.ghui.v2er.util.Theme;
import me.ghui.v2er.R;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.ClipboardUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.WebUtils;
import me.ghui.v2er.util.Voast;

public class ContactFragment extends PreferenceFragmentCompat implements Preference.OnPreferenceClickListener {

    public static ContactFragment newInstance() {
        Bundle args = new Bundle();
        ContactFragment fragment = new ContactFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.contact_preferences, rootKey);
        findPreference(R.string.pref_key_contact_me_twitter).setOnPreferenceClickListener(this);
        findPreference(R.string.pref_key_contact_me_tg).setOnPreferenceClickListener(this);
        Preference wechatgroupItem = findPreference(R.string.pref_key_contact_me_wechat);
        if (UserUtils.isPro()) {
            wechatgroupItem.setOnPreferenceClickListener(this);
        } else {
            getPreferenceScreen().removePreference(wechatgroupItem);
        }
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        View rootView = getView();
        rootView.setBackgroundColor(Theme.getColor(R.attr.page_bg_color, getActivity()));
    }

    @Override
    public boolean onPreferenceClick(Preference preference) {
        String key = preference.getKey();
        if (key.equals(getString(R.string.pref_key_contact_me_jike))) {
            IntentUtils.jumpToJikeProfileInfo(getActivity());
        } else if (key.equals(getString(R.string.pref_key_contact_me_tg))) {
            WebUtils.openWap("https://t.me/+Qb5d1yMWKdZ9P7Zj", getActivity());
        } else if (key.equals(getString(R.string.pref_key_contact_me_weibo))) {
            IntentUtils.jumpToWeiboProfileInfo(getActivity());
        } else if (key.equals(getString(R.string.pref_key_contact_me_mail))) {
            IntentUtils.sendOfficalV2erEmail(getActivity());
        } else if (key.equals(getString(R.string.pref_key_contact_me_wechat))) {
            // copy wechat to clipboard
            ClipboardUtils.copy(getString(R.string.wechat_username));
            Voast.show("已复制微信号(lessmoreio)，请加我为好友后我拉你入群", true);
        } else if (key.equals(getString(R.string.pref_key_contact_me_twitter))) {
            IntentUtils.jumpToTwitterProfilePage(getActivity());
        }
        return true;
    }

    private Preference findPreference(@StringRes int prefKey) {
        return findPreference(getString(prefKey));
    }

}
