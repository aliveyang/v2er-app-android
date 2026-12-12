package me.ghui.v2er.util;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.util.DisplayMetrics;

import androidx.browser.customtabs.CustomTabsIntent;
import androidx.browser.customtabs.CustomTabColorSchemeParams;

import java.io.File;
import java.io.Serializable;

import me.ghui.v2er.R;
import me.ghui.v2er.general.App;
import me.ghui.v2er.general.ImgFileProvider;
import me.ghui.v2er.network.bean.UserInfo;

import static android.content.Intent.FLAG_ACTIVITY_NEW_TASK;

public final class IntentUtils {

    private IntentUtils() {
    }

    public static CustomTabsIntent buildCustomTabsIntent(Context context) {
        int toolbarColor = Theme.getColor(R.attr.colorPrimary, context);
        int pageColor = Theme.getColor(R.attr.page_bg_color, context);
        CustomTabsIntent.Builder builder = new CustomTabsIntent.Builder()
                .setToolbarColor(toolbarColor)
                .setNavigationBarColor(pageColor)
                .enableUrlBarHiding()
                .setShowTitle(true)
                .addDefaultShareMenuItem()
                .setStartAnimations(context, R.anim.open_enter_slide, R.anim.open_exit_slide)
                .setExitAnimations(context, R.anim.close_enter_slide, R.anim.close_exit_slide);

        CustomTabColorSchemeParams lightParams =
                new CustomTabColorSchemeParams.Builder()
                        .setToolbarColor(toolbarColor)
                        .setNavigationBarColor(pageColor)
                        .build();
        CustomTabColorSchemeParams darkParams =
                new CustomTabColorSchemeParams.Builder()
                        .setToolbarColor(Theme.getColor(R.attr.page_bg_color, context))
                        .setNavigationBarColor(pageColor)
                        .build();
        builder.setColorSchemeParams(CustomTabsIntent.COLOR_SCHEME_LIGHT, lightParams);
        builder.setColorSchemeParams(CustomTabsIntent.COLOR_SCHEME_DARK, darkParams);
        builder.setColorScheme(DarkModelUtils.isDarkMode()
                ? CustomTabsIntent.COLOR_SCHEME_DARK
                : CustomTabsIntent.COLOR_SCHEME_LIGHT);
        return builder.build();
    }

    public static <T extends Serializable> T getSerializableExtra(Intent intent,
                                                                  String key,
                                                                  Class<T> type) {
        if (intent == null || key == null || type == null) {
            return null;
        }
        try {
            Serializable value = intent.getSerializableExtra(key);
            return type.isInstance(value) ? type.cast(value) : null;
        } catch (RuntimeException e) {
            L.w("Ignored invalid serializable extra: " + key);
            return null;
        }
    }

    public static void openStorePage() {
        openStorePage(App.get().getPackageName());
    }

    public static void openStorePage(String pkgName) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkgName));
            intent.addFlags(FLAG_ACTIVITY_NEW_TASK);
            App.get().startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + pkgName));
            intent.addFlags(FLAG_ACTIVITY_NEW_TASK);
            App.get().startActivity(intent);
        }
    }

    public static void openInBrowser(String url, Context context) {
        CustomTabsIntent customTabsIntent = buildCustomTabsIntent(context);
        customTabsIntent.intent.setSelector(PkgUtils.getBrowserIntentExcludeV2er());
        try {
            customTabsIntent.launchUrl(context, Uri.parse(url));
        } catch (ActivityNotFoundException e) {
            Voast.show("没有可用的浏览器");
        }
    }

    public static void openInChrome(String url, Context context) {
        CustomTabsIntent customTabsIntent = buildCustomTabsIntent(context);
        customTabsIntent.intent.setPackage("com.android.chrome");
        try {
            customTabsIntent.launchUrl(context, Uri.parse(url));
        } catch (ActivityNotFoundException e) {
            openInBrowser(url, context);
        }
    }

    public static void sendEmail(Context context, String mail, String subject) {
        sendEmail(context, mail, subject, null);
    }

    public static void sendEmail(Context context, String mail, String subject, String content) {
        if (Check.isEmpty(mail)) {
            return;
        }
        String mailUri = mail.startsWith("mailto:") ? mail : "mailto:" + mail;
        try {
            Intent request = new Intent(Intent.ACTION_VIEW);
            request.setData(Uri.parse(mailUri));
            request.putExtra(Intent.EXTRA_SUBJECT, subject);
            request.putExtra(Intent.EXTRA_TEXT, content);
            context.startActivity(request);
        } catch (ActivityNotFoundException e) {
            Voast.show("There are no email clients installed.");
        }
    }

    public static void sendMigrateMail(Activity context) {
        String content = null;
        if (UserUtils.getUserInfo() != null) {
            content = "V2EX用户名：" + UserUtils.getUserName() + "\n";
        }
        content += "请输入您的Google play账户：\n";
        sendEmail(context, context.getString(R.string.feedback_email),
                "获取内购兑换码", content);
    }

    public static void sendOfficalV2erEmail(Activity context) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n\n\nPhoneInfo: ")
                .append("{")
                .append('\n')
                .append(" Release: ")
                .append(Build.VERSION.RELEASE)
                .append('\n')
                .append(" ,API Level: ")
                .append(Build.VERSION.SDK_INT)
                .append('\n')
                .append(" ,Brand: ")
                .append(Build.BRAND)
                .append('\n')
                .append(" ,Model: ")
                .append(Build.MODEL)
                .append('\n')
                .append(" ,AppVersion: ")
                .append(AppUtils.getVersionName())
                .append('\n');
        DisplayMetrics dm = ScaleUtils.getDisplayMetrics(context);
        sb.append(" ,Screen: ")
                .append(" ( ")
                .append(dm.widthPixels)
                .append(", ")
                .append(dm.heightPixels)
                .append(" ) ")
                .append('\n')
                .append(" ,Dpi: ")
                .append(dm.densityDpi)
                .append('\n')
                .append('}');
        UserInfo userInfo = UserUtils.getUserInfo();
        if (userInfo != null) {
            sb.append(" UserInfo: ")
                    .append("{ ")
                    .append('\n')
                    .append(" name: " + userInfo.getUserName())
                    .append('\n')
                    .append("} ");
        }
        String title = UserUtils.isPro() ? "【From V2er Pro】" : "【From V2er】";
        sendEmail(context, context.getString(R.string.feedback_email), title, sb.toString());
    }

    public static void jumpToJikeProfileInfo(Context context) {
        if (AppUtils.isAppInstalled("com.ruguoapp.jike")) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.addFlags(FLAG_ACTIVITY_NEW_TASK);
            intent.setData(Uri.parse(
                    "jike://page.jk/user/862E2527-9EBC-4CED-A431-F5971343307D"));
            App.get().startActivity(intent);
        } else {
            WebUtils.openWap(
                    "https://h5.okjike.com/partner-fe/?from=singlemessage&isappinstalled=0"
                            + "#/share?id=862E2527-9EBC-4CED-A431-F5971343307D"
                            + "&shareType=invite&jk=e7fd66b5",
                    context);
        }
    }

    public static void jumpToWeiboProfileInfo(Context context) {
        if (AppUtils.isAppInstalled("com.weico.international",
                "com.hengye.share", "com.sina.weibo")) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.addFlags(FLAG_ACTIVITY_NEW_TASK);
            intent.setData(Uri.parse("sinaweibo://userinfo?uid=3692784380"));
            App.get().startActivity(intent);
        } else {
            WebUtils.openWap("http://weibo.com/ghuiii", context);
        }
    }

    public static void jumpToTwitterProfilePage(Context context) {
        if (AppUtils.isAppInstalled("com.twitter.android")) {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.setData(Uri.parse("twitter://user?screen_name=gray_create"));
            context.startActivity(intent);
        } else {
            WebUtils.openWap("https://mobile.twitter.com/gray_create", context);
        }
    }

    public static void openApp(Context context, String packageName) {
        Intent i = context.getPackageManager().getLaunchIntentForPackage(packageName);
        if (i == null) {
            openStorePage(packageName);
            return;
        }
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        context.startActivity(i);
    }

    public static void shareImg(File imgFile, String imageType, Context context) {
        if (Check.isEmpty(imageType)) {
            return;
        }
        Uri uri = ImgFileProvider.getUriForFile(context,
                context.getString(R.string.glide_img_provider), imgFile);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("image/" + imageType);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        try {
            context.startActivity(Intent.createChooser(intent, "Share image"));
        } catch (ActivityNotFoundException e) {
            Voast.show("没有可用的分享应用");
        }
    }

    public static Drawable scaleImage(Drawable image, float scaleFactor) {
        if (!(image instanceof BitmapDrawable)) {
            return image;
        }
        Bitmap bitmap = ((BitmapDrawable) image).getBitmap();
        int sizeX = Math.round(image.getIntrinsicWidth() * scaleFactor);
        int sizeY = Math.round(image.getIntrinsicHeight() * scaleFactor);
        Bitmap resized = Bitmap.createScaledBitmap(bitmap, sizeX, sizeY, false);
        return new BitmapDrawable(App.get().getResources(), resized);
    }
}
