package dev.mono.local;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.Month;
import java.util.Locale;
import org.json.JSONObject;

final class YearRecapDialog {
  static final int SAVE_PNG = 15;
  private static final String PENDING = "pendingYearRecapPng";

  static boolean available(MonoApp app) {
    return LocalDate.now().getMonth() == Month.DECEMBER && app.prefs.getBoolean("yearRecap", true);
  }

  private static String hex(int value) {
    return String.format(Locale.ROOT, "#%06x", value & 0xffffff);
  }

  @SuppressLint("SetJavaScriptEnabled")
  static Dialog open(Activity activity, MonoApp app) {
    Dialog dialog = new Dialog(activity);
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
    WebView web = new WebView(activity);
    MobilePalette palette = new MobilePalette(app);
    String lang = app.prefs.getString("lang", "ru");
    boolean reduced = !MicroMotion.enabled(activity.getWindow().getDecorView());
    web.setBackgroundColor(palette.surface);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setAllowFileAccess(false);
    web.getSettings().setAllowContentAccess(false);
    web.getSettings().setBlockNetworkLoads(true);
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return true;
      }
    });
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void close() { app.main.post(dialog::dismiss); }

      @JavascriptInterface public void ready() {
        app.io.execute(() -> {
          String script;
          try {
            JSONObject library = new JSONObject(app.repo.exportLibraryJson());
            JSONObject settings = new JSONObject().put("lang", lang).put("reduced", reduced)
                .put("colors", new JSONObject().put("surface", hex(palette.surface))
                    .put("text", hex(palette.ink)).put("mark", hex(palette.accent)));
            script = "RecapViewer.start(" + library.getJSONArray("tracks") + ","
                + app.repo.exportStatsJson() + "," + settings + ")";
          } catch (Exception error) {
            script = "RecapViewer.fail(" + JSONObject.quote(lang) + ")";
          }
          String command = script;
          app.main.post(() -> {
            if (dialog.isShowing() && available(app)) web.evaluateJavascript(command, null);
          });
        });
      }

      @JavascriptInterface public void save(String encoded, String filename) {
        if (!available(app) || !filename.matches("PAIN-[0-9]{4}-[0-9]{2}-[a-z]+\\.png")) return;
        app.io.execute(() -> {
          File file = null;
          try {
            file = File.createTempFile("year-recap-", ".png", activity.getCacheDir());
            Files.write(file.toPath(), Base64.decode(encoded, Base64.NO_WRAP));
            File output = file;
            app.main.post(() -> {
              if (!dialog.isShowing() || !available(app)) { output.delete(); return; }
              // Only one system picker is visible at a time. Recover an abandoned export.
              String previous = app.prefs.getString(PENDING, null);
              if (previous != null) new File(activity.getCacheDir(), previous).delete();
              app.prefs.edit().putString(PENDING, output.getName()).apply();
              Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                  .setType("image/png").putExtra(Intent.EXTRA_TITLE, filename);
              try { activity.startActivityForResult(picker, SAVE_PNG); }
              catch (RuntimeException error) { finishSave(activity, app, null); showError(activity, app); }
            });
          } catch (Exception error) {
            if (file != null) file.delete();
            showError(activity, app);
          }
        });
      }
    }, "RecapNative");
    dialog.setContentView(web);
    dialog.setOnDismissListener(ignored -> {
      web.removeJavascriptInterface("RecapNative");
      if (web.getParent() instanceof ViewGroup parent) parent.removeView(web);
      web.destroy();
    });
    dialog.show();
    dialog.getWindow().setLayout(-1, -1);
    web.loadUrl("file:///android_asset/year-recap/index.html");
    return dialog;
  }

  static void finishSave(Activity activity, MonoApp app, Uri target) {
    String name = app.prefs.getString(PENDING, null);
    if (name == null) return;
    app.prefs.edit().remove(PENDING).apply();
    File file = new File(activity.getCacheDir(), name);
    app.io.execute(() -> {
      try {
        if (target != null) {
          try (OutputStream out = activity.getContentResolver().openOutputStream(target, "wt")) {
            if (out == null) throw new IOException("No output stream");
            Files.copy(file.toPath(), out);
          }
        }
      } catch (IOException | RuntimeException error) {
        showError(activity, app);
      } finally { file.delete(); }
    });
  }

  private static void showError(Activity activity, MonoApp app) {
    app.main.post(() -> Toast.makeText(activity, app.prefs.getString("lang", "ru").equals("ru")
        ? "Не удалось сохранить PNG" : "Could not save PNG", Toast.LENGTH_SHORT).show());
  }
}
