// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.tool.impl;

import android.graphics.Bitmap;

import site.bhavishya.agent.BhavishyaApplication;
import site.bhavishya.agent.R;
import site.bhavishya.agent.service.BhavishyaAccessibilityService;
import site.bhavishya.agent.tool.BaseTool;
import site.bhavishya.agent.tool.ToolParameter;
import site.bhavishya.agent.tool.ToolResult;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class TakeScreenshotTool extends BaseTool {

    /** Longest side sent to the model. Phones are ~2400 px tall; 1280 keeps text readable. */
    private static final int MAX_EDGE_PX = 1280;
    private static final int JPEG_QUALITY = 75;
    /** Screenshots are only needed for the current task; keep the cache from growing. */
    private static final int KEEP_FILES = 10;

    private static void pruneOldScreenshots(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length < KEEP_FILES) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i <= files.length - KEEP_FILES; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    @Override
    public String getName() {
        return "take_screenshot";
    }

    @Override
    public String getDisplayName() {
        return BhavishyaApplication.Companion.getInstance().getString(R.string.tool_name_screenshot);
    }

    @Override
    public String getDescriptionEN() {
        return "See the current screen as an image. The screenshot is attached to your next turn so you can look at it. Use it when get_screen_info does not show what you need: pictures, maps, games, video, canvas/WebView content, unlabeled icons, or to check what the screen really looks like. Prefer get_screen_info for normal text and buttons (cheaper). Requires Android 11+.";
    }

    @Override
    public String getDescriptionCN() {
        return "See the current screen as an image; the screenshot is attached to your next turn. Use it when get_screen_info is not enough (pictures, maps, games, canvas, unlabeled icons). Requires Android 11+.";
    }

    @Override
    public List<ToolParameter> getParameters() {
        return Collections.emptyList();
    }

    @Override
    public ToolResult execute(Map<String, Object> params) {
        BhavishyaAccessibilityService service = requireAccessibilityService();
        if (service == null) {
            return ToolResult.error("Accessibility service is not running");
        }

        Bitmap bitmap = service.takeScreenshot(5000);
        if (bitmap == null) {
            return ToolResult.error("Failed to take screenshot. Requires Android 11+ (API 30).");
        }

        try {
            Bitmap softBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (softBitmap != null) {
                bitmap.recycle();
                bitmap = softBitmap;
            }

            File dir = new File(BhavishyaApplication.Companion.getInstance().getCacheDir(), "screenshots");
            if (!dir.exists()) dir.mkdirs();

            // Small JPEG: enough detail for the vision model, and keeps each upload ~100-250 KB.
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            float scale = Math.min(1f, MAX_EDGE_PX / (float) Math.max(w, h));
            if (scale < 1f) {
                Bitmap scaled = Bitmap.createScaledBitmap(bitmap, Math.round(w * scale), Math.round(h * scale), true);
                if (scaled != bitmap) {
                    bitmap.recycle();
                    bitmap = scaled;
                }
            }
            pruneOldScreenshots(dir);
            String filename = System.currentTimeMillis() + ".jpg";
            File file = new File(dir, filename);

            try (FileOutputStream fos = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos);
            }
            bitmap.recycle();

            return ToolResult.success(file.getAbsolutePath());
        } catch (Exception e) {
            bitmap.recycle();
            return ToolResult.error("Failed to save screenshot: " + e.getMessage());
        }
    }
}
