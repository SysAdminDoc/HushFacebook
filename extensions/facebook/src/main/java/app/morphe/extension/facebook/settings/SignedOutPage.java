/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.shared.ui.Dim.dp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.app.DialogFragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.media.PictureInPicture;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.ExternalBrowser;
import app.morphe.extension.facebook.misc.SignedOutProfile;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * A post's comment on Facebook's website, signed out, in a full screen of our own (D#336).
 *
 * <p>Facebook's own web screen can't show it. It's signed in, and Facebook's server answers every
 * address of a post there with a jump back to the app ({@code fb://native_post}), whichever form it
 * takes. A signed-out visitor gets the page, with the comment first, marked, and its replies open
 * under it. So the page loads with cookies of its own ({@link SignedOutProfile}), and the jump its
 * script still makes goes nowhere.
 *
 * <p>A post that isn't public sends a signed-out visitor to a sign-in page. This one closes then and
 * says why.
 */
@SuppressWarnings("deprecation") // Framework fragments, as SettingsDialog.
public final class SignedOutPage extends DialogFragment {
    static final String TAG = "hushfacebook_signed_out_page";
    private static final String ADDRESS = "hushfacebook_address";

    /**
     * Puts the comment under the page's bar and folds the "Get the full experience" sheet away, by
     * the handle it has for that. The sheet comes a moment after the page and stops it scrolling, so
     * both are looked for until they've been seen. The comment is the first block as wide as the
     * page in a light blue. Neither is known by a name: the page's class names change with each
     * build of it. Nothing happens when they aren't found, or once the reader has scrolled.
     */
    static final String LAND = "(function(){if(window.hushLanding)return;window.hushLanding=true;"
            + "var tries=0,landed=false,folded=false;function box(e){return e.getBoundingClientRect()}"
            + "function go(){[].forEach.call(document.querySelectorAll('[role=dialog]'),function(e){"
            + "var h=e.querySelector('button'),r=box(e);"
            + "if(h&&!h.innerText.trim()&&e.previousElementSibling&&r.height>=50&&r.height<innerHeight){h.click();folded=true}});"
            + "if(scrollY>5)landed=true;if(!landed){var all=document.querySelectorAll('body div');"
            + "for(var i=0;i<all.length;i++){var r=box(all[i]);"
            + "if(r.width<innerWidth*0.9||r.height<20||r.height>innerHeight*2)continue;"
            + "var c=getComputedStyle(all[i]).backgroundColor.match(/[0-9.]+/g);"
            + "if(!c||c.length!=3||c[2]-c[0]<12||c[0]<150)continue;"
            + "scrollTo(0,r.top-64);landed=true;break}}"
            + "if(++tries<75&&!(landed&&folded))setTimeout(go,400)}go()})()";

    private WebView web;
    private ProgressBar loading;
    /** The reader has touched the page, so where it goes from here is their doing. */
    private boolean touched;
    /** Where the page stood in its own history before the first touch: Back closes it from there. */
    private int start;

    /** Shows [address] over [screen]. False when it can't show there now. */
    public static boolean open(Activity screen, String address) {
        if (screen.isFinishing() || screen.isDestroyed() || AppLock.covering()) return false;
        FragmentManager fragments = screen.getFragmentManager();
        if (fragments.isStateSaved()) return false;
        if (fragments.findFragmentByTag(TAG) != null) return true;
        SignedOutPage page = new SignedOutPage();
        Bundle arguments = new Bundle();
        arguments.putString(ADDRESS, address);
        page.setArguments(arguments);
        page.show(fragments, TAG);
        return true;
    }

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScreenColors colors = ScreenColors.forScreen(getContext());
        setStyle(STYLE_NO_TITLE, colors == null ? android.R.style.Theme_Material_NoActionBar : colors.theme());
    }

    @Override
    public Dialog onCreateDialog(Bundle saved) {
        Dialog dialog = new Dialog(getActivity(), getTheme()) {
            @Override
            public void onBackPressed() {
                if (!back()) super.onBackPressed();
            }
        };
        Window window = dialog.getWindow();
        if (window != null) {
            int background = colors().background;
            window.setBackgroundDrawable(new ColorDrawable(background));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.setNavigationBarContrastEnforced(false);
            window.setStatusBarColor(background);
            window.setNavigationBarColor(background);
        }
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle saved) {
        Context context = getContext();
        ScreenColors colors = colors();
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colors.background);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            SettingsDialog.padForBars(view, insets);
            return insets;
        });
        root.addView(bar(context, colors));
        loading = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        loading.setIndeterminate(false);
        loading.setProgressTintList(ColorStateList.valueOf(colors.heading));
        root.addView(loading, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        web = new WebView(context);
        String address = getArguments() == null ? null : getArguments().getString(ADDRESS);
        if (address == null || !SignedOutProfile.wear(web)) {
            Logger.printInfo(() -> "Signed-out page: closed before it loaded anything");
            Utils.runOnMainThread(this::dismissAllowingStateLoss);
            return root;
        }
        prepare(web);
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        web.loadUrl(address);
        return root;
    }

    /** Close, and what the page is. */
    private View bar(Context context, ScreenColors colors) {
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(dp(4), dp(4), dp(12), dp(4));
        ImageButton close = new ImageButton(context);
        close.setImageDrawable(SettingsIcons.icon(context, SettingsIcons.CLOSE, colors.title));
        ScreenColors.pressFeedback(close, colors.title, true);
        close.setPadding(dp(12), dp(12), dp(12), dp(12));
        close.setContentDescription(L10n.t(context, "Close"));
        close.setOnClickListener(ignored -> dismissAllowingStateLoss());
        bar.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = new TextView(context);
        title.setText(L10n.t(context, "Facebook's website, signed out"));
        title.setTextColor(colors.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPaddingRelative(dp(8), 0, 0, 0);
        title.setAccessibilityHeading(true);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return bar;
    }

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"}) // The page is made by its script; the listener only watches.
    private void prepare(WebView view) {
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        view.setOnTouchListener((ignored, event) -> {
            touched = true;
            return false;
        });
        view.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView from, int progress) {
                loading.setProgress(progress);
                // Kept in place: the page would jump by the line's height at the end of every load.
                loading.setVisibility(progress >= 100 ? View.INVISIBLE : View.VISIBLE);
            }
        });
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView from, WebResourceRequest request) {
                return !loads(request.getUrl(), request.isForMainFrame(), request.hasGesture());
            }

            @Override
            public void onPageStarted(WebView from, String url, Bitmap icon) {
                Logger.printDebug(() -> "Signed-out page: loading " + path(url));
            }

            @Override
            public void onPageCommitVisible(WebView from, String url) {
                from.evaluateJavascript(LAND, null);
            }

            @Override
            public void onPageFinished(WebView from, String url) {
                from.evaluateJavascript(LAND, null);
            }

            @Override
            public void doUpdateVisitedHistory(WebView from, String url, boolean again) {
                if (!touched) start = from.copyBackForwardList().getCurrentIndex();
            }

            @Override
            public boolean onRenderProcessGone(WebView from, RenderProcessGoneDetail detail) {
                // Answering no here ends Facebook with it.
                Logger.printInfo(() -> "Signed-out page: its web process ended" + (detail.didCrash() ? " in a crash" : ""));
                dismissAllowingStateLoss();
                return true;
            }
        });
    }

    /** What the page does with a link to [link]: whether it loads in here. */
    boolean loads(Uri link, boolean wholePage, boolean tapped) {
        String scheme = link.getScheme();
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            // The page's own jump to the app, or a tap on Open app, which is where the reader came from.
            if (tapped && wholePage) dismissAllowingStateLoss();
            return false;
        }
        if (!wholePage) return true;
        if (!onFacebook(link)) {
            Activity screen = getActivity();
            // With no browser to send it to, the page follows the link itself.
            return screen == null || !ExternalBrowser.open(screen, link);
        }
        if (!signsIn(link)) return true;
        if (!tapped) {
            Logger.printInfo(() -> "Signed-out page: Facebook asked for a sign-in, so the post isn't public");
            Utils.showToastShort(L10n.t("Only public posts show replies on the web."));
        }
        dismissAllowingStateLoss();
        return false;
    }

    /** Whether [link] stays on Facebook's site, out of the shim it puts in front of other sites' links. */
    private static boolean onFacebook(Uri link) {
        String host = ExternalBrowser.destination(link).getHost();
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("facebook.com") || lower.endsWith(".facebook.com");
    }

    /** Whether [link] is one of Facebook's sign-in pages: /login, /unified/login_via/app, or any page that names a next one. */
    static boolean signsIn(Uri link) {
        List<String> path = link.getPathSegments();
        if (!path.isEmpty() && (path.get(0).equals("login") || path.get(0).equals("login.php"))) return true;
        return path.contains("login_via") || link.getQueryParameter("next") != null;
    }

    /** Goes back a page the reader opened from the comment's. False when there's none, and the screen closes. */
    private boolean back() {
        if (web == null || !web.canGoBack() || web.copyBackForwardList().getCurrentIndex() <= start) return false;
        web.goBack();
        return true;
    }

    private ScreenColors colors() {
        ScreenColors colors = ScreenColors.forScreen(getContext());
        return colors == null ? ScreenColors.black() : colors;
    }

    /** [url]'s path, for the debug log: what comes after it names the post and the comment. */
    @Nullable
    private static String path(@Nullable String url) {
        return url == null ? null : Uri.parse(url).getPath();
    }

    @Override
    public void onStart() {
        super.onStart();
        PictureInPicture.settingsShown(getActivity());
        Dialog dialog = getDialog();
        if (dialog != null) SettingsDialog.darkIcons(dialog.getWindow(), colors());
    }

    @Override
    public void onDismiss(android.content.DialogInterface dialog) {
        PictureInPicture.settingsClosed();
        super.onDismiss(dialog);
    }

    @Override
    public void onDestroyView() {
        if (web != null) {
            web.stopLoading();
            if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroyView();
    }
}
