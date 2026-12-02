
package com.jewelrypos.app;

import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PrintDocumentInfo;
import android.print.PageRange;
import android.print.PrintDocumentAdapter;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.ViewGroup;

import java.io.OutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import com.getcapacitor.Plugin;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.JSObject;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.ActivityCallback;

@CapacitorPlugin(name = "PDFPrinter")
public class PDFPrinterPlugin extends Plugin {

    // ==============================
    // SAVE REPORT AS PDF
    // ==============================

    @PluginMethod
    public void savePDF(PluginCall call) {

        String html = call.getString("html");

        if (html == null || html.trim().isEmpty()) {
            call.reject("Report content is empty.");
            return;
        }

        Activity activity = getActivity();

        if (activity == null) {
            call.reject("Android activity is unavailable.");
            return;
        }

        activity.runOnUiThread(() -> {

            final WebView webView = new WebView(activity);
            final boolean[] cleaned = {false};

            Runnable cleanup = () -> {
                if (cleaned[0]) return;
                cleaned[0] = true;

                if (webView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) webView.getParent()).removeView(webView);
                }

                webView.stopLoading();
                webView.destroy();
            };

            try {
                webView.setBackgroundColor(android.graphics.Color.WHITE);
                webView.getSettings().setJavaScriptEnabled(false);

                activity.addContentView(
                    webView,
                    new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                );

                webView.setWebViewClient(new WebViewClient() {

                    private boolean printed = false;

                    @Override
                    public void onPageFinished(WebView view, String url) {

                        if (printed) return;
                        printed = true;

                        view.post(() -> {

                            try {
                                PrintManager printManager =
                                    (PrintManager) activity.getSystemService(
                                        Context.PRINT_SERVICE
                                    );

                                if (printManager == null) {
                                    cleanup.run();
                                    call.reject("Android print service unavailable.");
                                    return;
                                }

                                PrintDocumentAdapter originalAdapter =
                                    view.createPrintDocumentAdapter(
                                        "Jewelry-POS-Report"
                                    );

                                PrintDocumentAdapter adapter =
                                    new PrintDocumentAdapter() {

                                    @Override
                                    public void onStart() {
                                        originalAdapter.onStart();
                                    }

                                    @Override
                                    public void onLayout(
                                        PrintAttributes oldAttributes,
                                        PrintAttributes newAttributes,
                                        CancellationSignal cancellationSignal,
                                        LayoutResultCallback callback,
                                        Bundle extras
                                    ) {
                                        originalAdapter.onLayout(
                                            oldAttributes,
                                            newAttributes,
                                            cancellationSignal,
                                            callback,
                                            extras
                                        );
                                    }

                                    @Override
                                    public void onWrite(
                                        PageRange[] pages,
                                        ParcelFileDescriptor destination,
                                        CancellationSignal cancellationSignal,
                                        WriteResultCallback callback
                                    ) {
                                        originalAdapter.onWrite(
                                            pages,
                                            destination,
                                            cancellationSignal,
                                            callback
                                        );
                                    }

                                    @Override
                                    public void onFinish() {
                                        try {
                                            originalAdapter.onFinish();
                                        } finally {
                                            activity.runOnUiThread(cleanup);
                                        }
                                    }
                                };

                                PrintAttributes attributes =
                                    new PrintAttributes.Builder()
                                        .setMediaSize(
                                            PrintAttributes.MediaSize.ISO_A4
                                        )
                                        .setColorMode(
                                            PrintAttributes.COLOR_MODE_COLOR
                                        )
                                        .build();

                                printManager.print(
                                    "Jewelry POS Report",
                                    adapter,
                                    attributes
                                );

                                JSObject result = new JSObject();
                                result.put("opened", true);
                                call.resolve(result);

                            } catch (Exception e) {
                                cleanup.run();
                                call.reject(
                                    "PDF printing failed: " + e.getMessage()
                                );
                            }
                        });
                    }
                });

                webView.loadDataWithBaseURL(
                    "https://localhost/",
                    html,
                    "text/html",
                    "UTF-8",
                    null
                );

            } catch (Exception e) {
                cleanup.run();
                call.reject(
                    "Unable to open PDF printing: " + e.getMessage()
                );
            }
        });
    }

    // ==============================
    // SAVE BACKUP FILE
    // ==============================

    @PluginMethod
    public void saveBackup(PluginCall call) {

        String content = call.getString("content");
        String fileName = call.getString("fileName");

        if (content == null || content.trim().isEmpty()) {
            call.reject("Backup content is empty.");
            return;
        }

        if (fileName == null || fileName.trim().isEmpty()) {
            fileName = "Jewelry-POS-Backup.json";
        }

        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, fileName);

            startActivityForResult(call, intent, "backupResult");

        } catch (Exception e) {
            call.reject("Unable to open backup location: " + e.getMessage());
        }
    }

    // ==============================
    // VERIFY BACKUP FILE
    // ==============================

    @ActivityCallback
    private void backupResult(PluginCall call, ActivityResult result) {

        if (call == null) return;

        if (result == null || result.getResultCode() != Activity.RESULT_OK) {
            call.reject("Backup cancelled.");
            return;
        }

        Intent data = result.getData();

        if (data == null || data.getData() == null) {
            call.reject("No backup location selected.");
            return;
        }

        try {
            String content = call.getString("content");

            if (content == null || content.trim().isEmpty()) {
                call.reject("Backup content is unavailable.");
                return;
            }

            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

            if (bytes.length == 0) {
                call.reject("Backup data is empty.");
                return;
            }

            Uri uri = data.getData();

            if (getContext() == null) {
                call.reject("Android storage context is unavailable.");
                return;
            }

            // 1. Write backup data.
            try (OutputStream output = getContext()
                    .getContentResolver()
                    .openOutputStream(uri, "wt")) {

                if (output == null) {
                    call.reject("Cannot open backup file.");
                    return;
                }

                output.write(bytes);
                output.flush();
            }

            // 2. Read the file back.
            long savedBytes = 0;

            try (InputStream input = getContext()
                    .getContentResolver()
                    .openInputStream(uri)) {

                if (input == null) {
                    call.reject("Cannot verify saved backup file.");
                    return;
                }

                byte[] buffer = new byte[8192];
                int count;

                while ((count = input.read(buffer)) != -1) {
                    savedBytes += count;
                }
            }

            // 3. Verify file size.
            if (savedBytes <= 0 || savedBytes != bytes.length) {
                call.reject(
                    "Backup verification failed. Expected: "
                    + bytes.length + " bytes, found: "
                    + savedBytes + " bytes."
                );
                return;
            }

            // 4. Report success.
            JSObject response = new JSObject();
            response.put("saved", true);
            response.put("bytes", savedBytes);
            response.put("uri", uri.toString());

            android.util.Log.i(
                "JewelryPOS",
                "Backup verified successfully. Bytes: " + savedBytes
            );

            call.resolve(response);

        } catch (Exception e) {
            android.util.Log.e("JewelryPOS", "Backup error", e);
            call.reject("Backup failed: " + e.getMessage());
        }
    }
}
