// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import site.bhavishya.agent.BhavishyaApplication;
import site.bhavishya.agent.utils.XLog;
import site.bhavishya.agent.utils.KVUtils;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import site.bhavishya.agent.utils.UiTextMatchUtils;

/**
 * Core accessibility service that provides all device interaction capabilities.
 * Singleton-pattern: the running instance is accessible via {@link #getInstance()}.
 */
public class BhavishyaAccessibilityService extends AccessibilityService {

    private static final String TAG = "BhavishyaA11yService";
    private static volatile BhavishyaAccessibilityService instance;
    private PaymentAppGuard paymentAppGuard;

    public static BhavishyaAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    /**
     * Checks whether Bhavishya is enabled in Android's Accessibility settings.
     * This does NOT mean the service is connected — use {@link #isRunning()} for that.
     * Use this to distinguish "not enabled" (user action needed) from "enabled but
     * still binding" (just wait).
     */
    public static boolean isEnabledInSettings(Context context) {
        try {
            int accessibilityEnabled = Settings.Secure.getInt(
                    context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0);
            if (accessibilityEnabled != 1) {
                return false;
            }
            String enabledServices = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabledServices == null || enabledServices.isEmpty()) return false;
            String myService = context.getPackageName() + "/"
                    + BhavishyaAccessibilityService.class.getName();
            return enabledServices.contains(myService);
        } catch (Exception e) {
            XLog.e(TAG, "Failed to check accessibility settings", e);
            return false;
        }
    }

    /**
     * Waits up to {@code timeoutMs} milliseconds for the service to connect.
     * Use this instead of {@link #isRunning()} when the caller is on a background thread
     * and can afford a brief wait — e.g., processing an incoming channel message at app
     * startup before {@link #onServiceConnected()} has fired.
     */
    public static boolean awaitRunning(long timeoutMs) {
        if (instance != null) return true;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            if (instance != null) return true;
        }
        return false;
    }

    /**
     * Return the connected service immediately when possible. If Android has the service enabled
     * but it is momentarily rebinding, wait briefly instead of treating it as a hard failure.
     */
    public static BhavishyaAccessibilityService getConnectedInstance(long timeoutMs) {
        BhavishyaAccessibilityService service = instance;
        if (service != null) return service;

        Context app = BhavishyaApplication.Companion.getInstance();
        if (app == null || !isEnabledInSettings(app)) {
            return null;
        }

        XLog.w(TAG, "Accessibility service not attached yet, waiting up to " + timeoutMs + "ms for rebind");
        return awaitRunning(timeoutMs) ? instance : null;
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        KVUtils.INSTANCE.noteAccessibilityConnected();
        KVUtils.INSTANCE.noteAccessibilityHeartbeat();
        XLog.i(TAG, "Accessibility service connected");
        KeyboardSuppressor.INSTANCE.onServiceConnected(this);
        ForegroundService.Companion.syncToBackgroundState(this);
        maybeReturnToAppAfterPermissionFlow();
        if (paymentAppGuard != null) paymentAppGuard.stop();
        paymentAppGuard = new PaymentAppGuard(this);
        paymentAppGuard.onConnected();
        // Back on after a payment-app pause: bring the notch island back.
        site.bhavishya.agent.floating.FloatingCircleManager.INSTANCE.resumeAfterSecureApp();
        registerShortcutButton();
    }

    /** The accessibility shortcut button (nav bar / floating button) calls Momo with the mic open. */
    private final android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback shortcutButton =
        new android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback() {
            @Override
            public void onClicked(android.accessibilityservice.AccessibilityButtonController controller) {
                XLog.i(TAG, "accessibility shortcut button → Momo + mic");
                site.bhavishya.agent.floating.FloatingCircleManager.INSTANCE.startVoiceFromShortcut();
            }
        };

    private void registerShortcutButton() {
        try {
            getAccessibilityButtonController().unregisterAccessibilityButtonCallback(shortcutButton);
            getAccessibilityButtonController().registerAccessibilityButtonCallback(shortcutButton);
        } catch (Exception e) {
            XLog.w(TAG, "accessibility button unavailable", e);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        KVUtils.INSTANCE.noteAccessibilityHeartbeat();
        if (paymentAppGuard != null) paymentAppGuard.onEvent(event);
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getPackageName() != null
                && PermissionDialog.isController(this, event.getPackageName().toString())) {
            site.bhavishya.agent.agent.PermissionConsentSession.notePermissionWindowChanged();
        }
        // Debug: log notification events from messaging apps
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            XLog.d(TAG, "Notification event from: " + event.getPackageName());
        }
        // Momo stays above the keyboard (v4).
        if (event != null) KeyboardWatch.INSTANCE.onEvent(event.getEventType());
        // Skills: screen-change signal for event-driven waits, and teach mode.
        site.bhavishya.agent.autoskill.ScreenSignal.onEvent(event, getPackageName());
        site.bhavishya.agent.autoskill.SkillRecorder.onEvent(this, event);
        // Q167/Q178: ads in the player Bhavishya just started are skipped or muted, with no AI.
        site.bhavishya.agent.media.AdWatch.INSTANCE.onEvent(event);
        // Test report: which app is in front (only when it changes).
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getPackageName() != null) {
            String pkg = event.getPackageName().toString();
            if (!pkg.equals(lastFrontPackage)) {
                lastFrontPackage = pkg;
                site.bhavishya.agent.utils.SessionTrace.eventKV("app_in_front", "package", pkg,
                    "screen", event.getClassName() == null ? null : event.getClassName().toString());
            }
        }
        // Auto-reply: check incoming messaging notifications
        try {
            AutoReplyManager.getInstance().onAccessibilityEvent(event);
        } catch (Exception e) {
            XLog.e(TAG, "AutoReplyManager error in onAccessibilityEvent", e);
        }
    }

    private String lastFrontPackage = "";

    /** The app that last came to the front (for plain "what blocked me" lines). */
    public String getFrontPackage() {
        return lastFrontPackage;
    }

    @Override
    public void onInterrupt() {
        if (paymentAppGuard != null) paymentAppGuard.stop();
        KVUtils.INSTANCE.noteAccessibilityInterrupted();
        XLog.w(TAG, "Accessibility service interrupted");
        ForegroundService.Companion.syncToBackgroundState(this);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (paymentAppGuard != null) paymentAppGuard.stop();
        TapHighlight.release(this);
        site.bhavishya.agent.autoskill.SkillPill.INSTANCE.hide();
        try { getAccessibilityButtonController().unregisterAccessibilityButtonCallback(shortcutButton); } catch (Exception ignored) {}
        // After the payment-app pause (disableSelf) Android unbinds but may not destroy us right away.
        // Forget this instance now, so the app never reports "on" for a service that is gone and a
        // re-enable from Settings is seen as a fresh connection (the toggle used to look stuck).
        if (instance == this) {
            instance = null;
            KVUtils.INSTANCE.noteAccessibilityDisconnected();
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (paymentAppGuard != null) paymentAppGuard.stop();
        TapHighlight.release(this);
        super.onDestroy();
        instance = null;
        KVUtils.INSTANCE.noteAccessibilityDisconnected();
        XLog.i(TAG, "Accessibility service destroyed");
        ForegroundService.Companion.syncToBackgroundState(this);
    }

    /** Return once to chat after an app-initiated permission flow, without navigating other apps. */
    private void maybeReturnToAppAfterPermissionFlow() {
        boolean pendingReturn;
        try {
            pendingReturn = KVUtils.INSTANCE.consumePendingAccessibilityReturn(120_000L);
        } catch (Exception e) {
            XLog.w(TAG, "Failed to read pending accessibility return flag", e);
            return;
        }
        if (!pendingReturn) {
            XLog.i(TAG, "Accessibility chat return: no fresh pending request; staying on current screen");
            return;
        }

        XLog.i(TAG, "Accessibility chat return: pending request consumed; scheduling in 700ms");
        Handler mainHandler = new Handler(Looper.getMainLooper());
        mainHandler.postDelayed(() -> {
            boolean connected = instance == this;
            boolean enabled = isEnabledInSettings(this);
            XLog.i(TAG, "Accessibility chat return: connected=" + connected + ", enabled=" + enabled);
            if (!connected || !enabled) {
                XLog.i(TAG, "Accessibility chat return: skipped because service is no longer ready");
                return;
            }
            try {
                // Back to the screen that asked (chat or settings).
                Intent intent = site.bhavishya.agent.AppCapabilityCoordinator.returnIntent(this);
                XLog.i(TAG, "Accessibility chat return: requesting existing chat foreground");
                startActivity(intent);
            } catch (Exception e) {
                XLog.e(TAG, "Accessibility chat return: failed to open chat after service connected", e);
                android.widget.Toast.makeText(this,
                        site.bhavishya.agent.R.string.accessibility_chat_return_failed,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }, 700);
    }

    // ======================== Gesture Operations ========================

    /**
     * Performs a tap at the given screen coordinates.
     */
    public boolean performTap(int x, int y) {
        return performTap(x, y, 100);
    }

    public boolean performTap(int x, int y, long durationMs) {
        if (!highlightedTap) {
            Rect known = knownBoundsAt(x, y);
            if (known != null) TapHighlight.show(this, known); else TapHighlight.showPoint(this, x, y);
        }
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, durationMs);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(stroke)
                .build();
        return dispatchGestureSync(gesture);
    }

    /**
     * Performs a long press at the given screen coordinates.
     */
    public boolean performLongPress(int x, int y, long durationMs) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, durationMs);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(stroke)
                .build();
        return dispatchGestureSync(gesture);
    }

    /**
     * Performs a swipe gesture from (startX, startY) to (endX, endY).
     */
    public boolean performSwipe(int startX, int startY, int endX, int endY, long durationMs) {
        Path path = new Path();
        path.moveTo(startX, startY);
        path.lineTo(endX, endY);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, durationMs);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(stroke)
                .build();
        return dispatchGestureSync(gesture);
    }

    /**
     * Dispatches a gesture and waits for it to complete synchronously.
     */
    private boolean dispatchGestureSync(GestureDescription gesture) {
        requireOrdinaryScreen();
        PermissionDialog.requireGestureAllowed(this);
        // If this gesture crosses the notch island, let it pass through to the app underneath.
        return site.bhavishya.agent.floating.FloatingCircleManager.INSTANCE.duringGesture(
                gestureBounds(gesture), () -> dispatchGestureAndWait(gesture));
    }

    /** Screen area covered by all strokes of [gesture], or null if it can't be measured. */
    private static android.graphics.RectF gestureBounds(GestureDescription gesture) {
        try {
            android.graphics.RectF all = null;
            for (int i = 0; i < gesture.getStrokeCount(); i++) {
                android.graphics.RectF r = new android.graphics.RectF();
                gesture.getStroke(i).getPath().computeBounds(r, true);
                // A tap is a zero-size path: give it a finger-sized area.
                r.inset(-24f, -24f);
                if (all == null) all = r; else all.union(r);
            }
            return all;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean dispatchGestureAndWait(GestureDescription gesture) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean result = new AtomicBoolean(false);

        boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                result.set(true);
                latch.countDown();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                result.set(false);
                latch.countDown();
            }
        }, null);

        if (!dispatched) {
            return false;
        }

        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return result.get();
    }

    // ======================== Node Operations ========================

    /**
     * Finds all nodes matching the given text.
     */
    public List<AccessibilityNodeInfo> findNodesByText(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String query = text != null ? text.trim() : "";
        if (root == null || query.isEmpty()) {
            return new ArrayList<>();
        }

        List<AccessibilityNodeInfo> directMatches = root.findAccessibilityNodeInfosByText(query);
        if (directMatches != null && !directMatches.isEmpty()) {
            return directMatches;
        }

        LinkedHashMap<String, AccessibilityNodeInfo> exactMatches = new LinkedHashMap<>();
        LinkedHashMap<String, AccessibilityNodeInfo> relaxedMatches = new LinkedHashMap<>();
        collectTextMatches(root, query, exactMatches, relaxedMatches);

        if (!exactMatches.isEmpty()) {
            return new ArrayList<>(exactMatches.values());
        }
        if (!relaxedMatches.isEmpty()) {
            return new ArrayList<>(relaxedMatches.values());
        }
        return new ArrayList<>();
    }

    /**
     * Finds all nodes matching the given view ID (e.g. "com.example:id/button").
     */
    public List<AccessibilityNodeInfo> findNodesById(String viewId) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return new ArrayList<>();
        }
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(viewId);
        return nodes != null ? nodes : new ArrayList<>();
    }

    /** Legacy callers only need task cancellation here, not a permission-screen poll. */
    // ======================== Notch island must stay invisible to the agent ========================

    /**
     * Never hand the agent our own notch island. After the user taps the island Android treats
     * it as the "active" window, and the agent would then read and click the island instead of
     * the app underneath. Bhavishya's real screens (activities) are still returned normally.
     */
    @Override
    public AccessibilityNodeInfo getRootInActiveWindow() {
        AccessibilityNodeInfo root = super.getRootInActiveWindow();
        if (root == null || !isOwnOverlayRoot(root)) return root;
        root.recycle();
        return topApplicationRoot();
    }

    /** True for windows of our own floating overlay (not our activities). */
    public boolean isOwnOverlayWindow(android.view.accessibility.AccessibilityWindowInfo window) {
        if (window == null || window.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) {
            return false;
        }
        AccessibilityNodeInfo root = window.getRoot();
        if (root == null) return false;
        try {
            return getPackageName().equals(String.valueOf(root.getPackageName()));
        } finally {
            root.recycle();
        }
    }

    private boolean isOwnOverlayRoot(AccessibilityNodeInfo root) {
        if (!getPackageName().equals(String.valueOf(root.getPackageName()))) return false;
        List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w.getId() == root.getWindowId()) {
                    return w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION;
                }
            }
            return false;
        } finally {
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) w.recycle();
        }
    }

    /** Root of the top-most real app window (what the user actually sees under the island). */
    private AccessibilityNodeInfo topApplicationRoot() {
        List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
        try {
            android.view.accessibility.AccessibilityWindowInfo best = null;
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                if (best == null || w.getLayer() > best.getLayer()) best = w;
            }
            return best != null ? best.getRoot() : null;
        } finally {
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) w.recycle();
        }
    }

    public void requireOrdinaryScreen() {
        site.bhavishya.agent.agent.PermissionConsentSession.checkCancellation();
    }

    public boolean performNodeAction(AccessibilityNodeInfo node, int action, Bundle args) {
        requireOrdinaryScreen();
        if (node == null) return false;
        PermissionDialog.validateNodeAction(this, node);
        boolean permission = PermissionDialog.isController(this, String.valueOf(node.getPackageName()));
        if (isKeyboardTrigger(node, action)) KeyboardSuppressor.INSTANCE.onInjecting();
        try {
            return node.performAction(action, args);
        } finally {
            if (permission) PermissionDialog.invalidateObservation();
        }
    }

    /** Focusing / clicking / filling a text field in another app would open the keyboard; we inject instead. */
    private boolean isKeyboardTrigger(AccessibilityNodeInfo node, int action) {
        if (action != AccessibilityNodeInfo.ACTION_SET_TEXT && action != AccessibilityNodeInfo.ACTION_PASTE
                && action != AccessibilityNodeInfo.ACTION_FOCUS && action != AccessibilityNodeInfo.ACTION_CLICK
                && action != AccessibilityNodeInfo.ACTION_SET_SELECTION) return false;
        if (!node.isEditable()) return false;
        CharSequence pkg = node.getPackageName();
        return pkg == null || !getPackageName().contentEquals(pkg);
    }

    public boolean clickNode(AccessibilityNodeInfo node) {
        requireOrdinaryScreen();
        if (node == null) {
            return false;
        }
        Rect target = new Rect();
        node.getBoundsInScreen(target);
        TapHighlight.show(this, target);
        highlightedTap = true;
        try {
            return clickNodeHighlighted(node);
        } finally {
            highlightedTap = false;
        }
    }

    /** Set while clickNode runs, so its fallback tap does not draw a second outline. */
    private volatile boolean highlightedTap = false;

    private boolean clickNodeHighlighted(AccessibilityNodeInfo node) {
        boolean nodeActionOnly = PermissionDialog.requiresNodeAction(this, node);
        if (node.isClickable()) {
            boolean clicked = performNodeAction(node, AccessibilityNodeInfo.ACTION_CLICK, null);
            if (clicked) {
                return true;
            }
            if (nodeActionOnly) {
                XLog.w(TAG, "Permission/sensitive ACTION_CLICK rejected; no gesture fallback");
                throw new PermissionDialogUnavailable("node_action_rejected");
            }
            XLog.w(TAG, "ACTION_CLICK returned false, falling back to parent/tap");
        }
        // Try clicking the parent if the node itself is not clickable
        AccessibilityNodeInfo parent = node.getParent();
        while (parent != null) {
            if (parent.isClickable()) {
                boolean clicked = performNodeAction(parent, AccessibilityNodeInfo.ACTION_CLICK, null);
                if (clicked) {
                    return true;
                }
                if (nodeActionOnly || PermissionDialog.requiresNodeAction(this, parent)) {
                    throw new PermissionDialogUnavailable("parent_node_action_rejected");
                }
            }
            parent = parent.getParent();
        }
        if (nodeActionOnly) throw new PermissionDialogUnavailable("click_action_unavailable");
        // Fallback: tap at center of node bounds
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return performTap(bounds.centerX(), bounds.centerY());
    }

    /**
     * Sets text on a node (for EditText fields).
     */
    public boolean setNodeText(AccessibilityNodeInfo node, String text) {
        requireOrdinaryScreen();
        if (node == null) {
            return false;
        }
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return performNodeAction(node, AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    /**
     * Types through the keyboard connection of whatever field has the cursor. Some apps draw fields
     * that refuse ACTION_SET_TEXT; this reaches them. Android 13 and later only.
     */
    public boolean typeIntoFocusedField(String text, boolean replace) {
        requireOrdinaryScreen();
        if (android.os.Build.VERSION.SDK_INT < 33) return false;
        android.accessibilityservice.InputMethod method = getInputMethod();
        android.accessibilityservice.InputMethod.AccessibilityInputConnection connection =
                method == null ? null : method.getCurrentInputConnection();
        if (connection == null) return false;
        KeyboardSuppressor.INSTANCE.onInjecting();
        if (replace) connection.deleteSurroundingText(200, 200);
        connection.commitText(text, 1, null);
        return true;
    }

    /**
     * Collects a tree representation of the current screen for AI analysis.
     */
    /** Node ID → center coordinates mapping for tap_node tool */
    private final java.util.concurrent.ConcurrentHashMap<String, int[]> nodeIdMap = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger nodeCounter = new java.util.concurrent.atomic.AtomicInteger(0);

    public String getScreenTree() {
        nodeIdMap.clear();
        nodeCounter.set(0);
        AccessibilityNodeInfo root = PermissionDialog.foregroundRoot(this);
        try {
            String permissionTree = PermissionDialog.describe(this, root);
            if (permissionTree != null) return permissionTree;
            StringBuilder sb = new StringBuilder();
            buildNodeTree(root, sb, 0);
            return sb.toString();
        } finally {
            root.recycle();
        }
    }

    /** Get center coordinates for a node ID (e.g. "n3"). Returns null if not found. */
    /** The smallest element from the last screen read that contains the point; no screen walk. */
    private Rect knownBoundsAt(int x, int y) {
        Rect best = null;
        long bestArea = Long.MAX_VALUE;
        for (int[] v : nodeIdMap.values()) {
            if (v.length < 6 || x < v[2] || x > v[4] || y < v[3] || y > v[5]) continue;
            long area = (long) (v[4] - v[2]) * (v[5] - v[3]);
            if (area > 0 && area < bestArea) {
                bestArea = area;
                best = new Rect(v[2], v[3], v[4], v[5]);
            }
        }
        return best;
    }

    public int[] getNodeCoordinates(String nodeId) {
        return nodeIdMap.get(nodeId);
    }

    /**
     * Collects a FULL tree representation of the current screen (debug only).
     * Includes ALL nodes with all properties, no filtering.
     * Useful for comparing with the filtered version to debug AI behavior.
     */
    public String getScreenTreeFull() {
        nodeIdMap.clear();
        nodeCounter.set(0);
        AccessibilityNodeInfo root = PermissionDialog.foregroundRoot(this);
        try {
            String permissionTree = PermissionDialog.describe(this, root);
            if (permissionTree != null) return permissionTree;
            StringBuilder sb = new StringBuilder();
            buildNodeTreeFull(root, sb, 0);
            return sb.toString();
        } finally {
            root.recycle();
        }
    }

    private void buildNodeTree(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null) {
            return;
        }

        // Skip nodes not visible on screen (elements in scroll containers that are off-screen)
        if (!node.isVisibleToUser()) {
            // Still traverse child nodes, because a parent being invisible does not mean all children are invisible
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    buildNodeTree(child, sb, depth);
                    child.recycle();
                }
            }
            return;
        }

        // Determine whether the current node is "meaningful" (has text/desc, is interactive/scrollable/editable/progress/slider)
        boolean hasText = node.getText() != null && node.getText().length() > 0;
        boolean hasDesc = node.getContentDescription() != null && node.getContentDescription().length() > 0;
        boolean isInteractive = node.isClickable() || node.isScrollable() || node.isEditable()
                || node.isCheckable() || node.isLongClickable();
        boolean isSlider = isSliderNode(node);
        CharSequence cn = node.getClassName();
        boolean isProgress = cn != null && cn.toString().contains("ProgressBar");
        boolean isMeaningful = hasText || hasDesc || isInteractive || isSlider || isProgress;

        if (isMeaningful) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            int cx = (bounds.left + bounds.right) / 2;
            int cy = (bounds.top + bounds.bottom) / 2;

            // Assign node ID for tap_node tool
            String nodeId = "n" + nodeCounter.incrementAndGet();
            // Center first (what callers tap), then the bounds for the tap outline.
            nodeIdMap.put(nodeId, new int[]{cx, cy, bounds.left, bounds.top, bounds.right, bounds.bottom});

            // Format: [n1] "text" tap edit (cx,cy)
            StringBuilder line = new StringBuilder();
            for (int d = 0; d < Math.min(depth, 4); d++) line.append("  ");

            line.append("[").append(nodeId).append("] ");

            if (hasText) {
                CharSequence text = node.getText();
                line.append("\"").append(text).append("\"");
            } else if (hasDesc) {
                line.append("\"").append(node.getContentDescription()).append("\"");
            }
            if (node.isClickable()) line.append(" tap");
            if (node.isEditable()) line.append(" edit");
            if (node.isScrollable()) line.append(" scroll");
            if (node.isCheckable()) line.append(node.isChecked() ? " on" : " off");
            line.append(" (").append(cx).append(",").append(cy).append(")");

            if (line.length() > 0) {
                sb.append(line).append("\n");
            }
        }

        // Child depth: if current node was skipped (not meaningful), children keep the same depth level
        int childDepth = isMeaningful ? depth + 1 : depth;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                buildNodeTree(child, sb, childDepth);
                child.recycle();
            }
        }
    }

    /**
     * Full node tree builder - outputs ALL nodes with ALL properties, no filtering.
     */
    private void buildNodeTreeFull(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null) {
            return;
        }

        String indent = "  ".repeat(depth);
        sb.append(indent);

        // className
        CharSequence className = node.getClassName();
        if (className != null) {
            String cls = className.toString();
            int dotIdx = cls.lastIndexOf('.');
            sb.append("[").append(dotIdx >= 0 ? cls.substring(dotIdx + 1) : cls).append("]");
        }

        // text
        if (node.getText() != null && node.getText().length() > 0) {
            CharSequence text = node.getText();
            if (text.length() > 200) {
                sb.append(" text=\"").append(text.subSequence(0, 200)).append("...\"");
            } else {
                sb.append(" text=\"").append(text).append("\"");
            }
        }

        // contentDescription
        if (node.getContentDescription() != null && node.getContentDescription().length() > 0) {
            sb.append(" desc=\"").append(node.getContentDescription()).append("\"");
        }

        // resource-id
        String resId = node.getViewIdResourceName();
        if (resId != null && !resId.isEmpty()) {
            sb.append(" id=\"").append(resId).append("\"");
        }

        // package
        if (node.getPackageName() != null) {
            sb.append(" pkg=\"").append(node.getPackageName()).append("\"");
        }

        // interaction states
        if (node.isClickable()) sb.append(" [clickable]");
        if (node.isLongClickable()) sb.append(" [long-clickable]");
        if (node.isScrollable()) sb.append(" [scrollable]");
        if (node.isEditable()) sb.append(" [editable]");
        if (node.isCheckable()) sb.append(node.isChecked() ? " [checked]" : " [unchecked]");
        if (!node.isEnabled()) sb.append(" [disabled]");
        if (node.isFocused()) sb.append(" [focused]");
        if (node.isSelected()) sb.append(" [selected]");
        if (!node.isVisibleToUser()) sb.append(" [invisible]");

        // slider range info
        if (isSliderNode(node)) {
            sb.append(" [slider]");
            AccessibilityNodeInfo.RangeInfo rangeInfo = node.getRangeInfo();
            if (rangeInfo != null) {
                sb.append(String.format(" range=[%.0f-%.0f, current=%.0f]",
                        rangeInfo.getMin(), rangeInfo.getMax(), rangeInfo.getCurrent()));
            }
        }

        // progress bar
        CharSequence cn = node.getClassName();
        if (cn != null && cn.toString().contains("ProgressBar")) {
            sb.append(" [loading]");
        }

        // bounds
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        sb.append(" bounds=").append(bounds.toShortString());

        sb.append("\n");

        // recurse all children
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                buildNodeTreeFull(child, sb, depth + 1);
                child.recycle();
            }
        }
    }

    /**
     * Recycles a list of AccessibilityNodeInfo nodes.
     * Call this after you are done using nodes returned by findNodesByText/findNodesById.
     */
    public static void recycleNodes(List<AccessibilityNodeInfo> nodes) {
        if (nodes == null) return;
        for (AccessibilityNodeInfo node : nodes) {
            if (node != null) {
                try {
                    node.recycle();
                } catch (Exception ignored) {
                    // Already recycled
                }
            }
        }
    }

    private void collectTextMatches(
            AccessibilityNodeInfo node,
            String query,
            Map<String, AccessibilityNodeInfo> exactMatches,
            Map<String, AccessibilityNodeInfo> relaxedMatches
    ) {
        if (node == null) return;

        addTextMatch(node, query, exactMatches, relaxedMatches);

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                collectTextMatches(child, query, exactMatches, relaxedMatches);
            } finally {
                child.recycle();
            }
        }
    }

    private void addTextMatch(
            AccessibilityNodeInfo node,
            String query,
            Map<String, AccessibilityNodeInfo> exactMatches,
            Map<String, AccessibilityNodeInfo> relaxedMatches
    ) {
        if (!node.isVisibleToUser()) return;

        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        CharSequence hint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? node.getHintText() : null;

        boolean exact = UiTextMatchUtils.matchesExactOrNormalized(text, query)
                || UiTextMatchUtils.matchesExactOrNormalized(description, query)
                || UiTextMatchUtils.matchesExactOrNormalized(hint, query);
        boolean relaxed = exact
                || UiTextMatchUtils.matchesRelaxed(text, query)
                || UiTextMatchUtils.matchesRelaxed(description, query)
                || UiTextMatchUtils.matchesRelaxed(hint, query);

        if (!relaxed) return;

        String nodeKey = buildNodeKey(node);
        if (exact) {
            if (!exactMatches.containsKey(nodeKey)) {
                exactMatches.put(nodeKey, AccessibilityNodeInfo.obtain(node));
            }
            return;
        }

        if (!relaxedMatches.containsKey(nodeKey)) {
            relaxedMatches.put(nodeKey, AccessibilityNodeInfo.obtain(node));
        }
    }

    private String buildNodeKey(AccessibilityNodeInfo node) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return String.valueOf(node.getClassName()) + "|"
                + String.valueOf(node.getText()) + "|"
                + String.valueOf(node.getContentDescription()) + "|"
                + bounds.toShortString();
    }

    /**
     * Finds a specific node and returns detailed info as a string.
     */
    public String getNodeDetail(AccessibilityNodeInfo node) {
        if (node == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("class=").append(node.getClassName());
        if (node.getText() != null) {
            sb.append(", text=\"").append(node.getText()).append("\"");
        }
        if (node.getContentDescription() != null) {
            sb.append(", desc=\"").append(node.getContentDescription()).append("\"");
        }
        sb.append(", clickable=").append(node.isClickable());
        sb.append(", enabled=").append(node.isEnabled());
        sb.append(", visible=").append(node.isVisibleToUser());
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        sb.append(", bounds=").append(bounds.toShortString());
        return sb.toString();
    }

    // ======================== Slider Detection (for buildNodeTree) ========================

    /**
     * Check if a node is a slider/seekbar type.
     * Used by buildNodeTree to ensure slider nodes are included in screen info.
     */
    private boolean isSliderNode(AccessibilityNodeInfo node) {
        CharSequence className = node.getClassName();
        if (className == null) return false;
        String cls = className.toString();
        return cls.contains("SeekBar")
                || cls.contains("Slider")
                || cls.contains("RatingBar")
                || node.getRangeInfo() != null;
    }

    // ======================== Global Actions ========================

    private boolean performOrdinaryGlobalAction(int action) {
        requireOrdinaryScreen();
        return performGlobalAction(action);
    }

    public boolean pressBack() {
        return performOrdinaryGlobalAction(GLOBAL_ACTION_BACK);
    }

    public boolean pressHome() {
        return performOrdinaryGlobalAction(GLOBAL_ACTION_HOME);
    }

    public boolean openRecentApps() {
        return performOrdinaryGlobalAction(GLOBAL_ACTION_RECENTS);
    }

    public boolean expandNotifications() {
        return performOrdinaryGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
    }

    public boolean collapseNotifications() {
        return performOrdinaryGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
    }

    public boolean lockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return performOrdinaryGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
        return false;
    }

    /**
     * Attempts to unlock the screen: wake up + swipe up.
     * Works for no-password / swipe lock screens.
     * If the device has PIN/pattern/password, the swipe will bring up the input screen.
     */
    public boolean unlockScreen() {
        try {
            // 1. Wake up screen
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                @SuppressWarnings("deprecation")
                android.os.PowerManager.WakeLock wl = pm.newWakeLock(
                        android.os.PowerManager.SCREEN_DIM_WAKE_LOCK | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "Bhavishya:unlock"
                );
                wl.acquire(3000);
                wl.release();
                // Wait for screen to turn on
                try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            }

            // 2. Simulate swipe-up gesture to unlock
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int centerX = dm.widthPixels / 2;
            int bottomY = (int) (dm.heightPixels * 0.8);
            int topY = (int) (dm.heightPixels * 0.2);
            return performSwipe(centerX, bottomY, centerX, topY, 300);
        } catch (Exception e) {
            XLog.e(TAG, "unlockScreen failed", e);
            return false;
        }
    }

    // ======================== Screenshot ========================

    /**
     * Takes a screenshot (requires API 30+).
     * Returns the bitmap or null on failure.
     */
    public Bitmap takeScreenshot(long timeoutMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null;
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Bitmap> bitmapRef = new AtomicReference<>(null);

        // Use a background executor for the callback to avoid deadlock
        // when takeScreenshot is called from the main thread (Tier 1 tools).
        java.util.concurrent.Executor bgExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
        takeScreenshot(Display.DEFAULT_DISPLAY, bgExecutor,
                new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult result) {
                        Bitmap bmp = Bitmap.wrapHardwareBuffer(
                                result.getHardwareBuffer(), result.getColorSpace());
                        bitmapRef.set(bmp);
                        result.getHardwareBuffer().close();
                        latch.countDown();
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        XLog.e(TAG, "Screenshot failed with error code: " + errorCode);
                        latch.countDown();
                    }
                });

        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return bitmapRef.get();
    }

    // ======================== Key Event Injection (TV Remote) ========================

    /**
     * Sends a key event via shell command. Works reliably on Android TV boxes.
     *
     * @param keyCode Android KeyEvent keycode (e.g. KeyEvent.KEYCODE_DPAD_UP = 19)
     * @return true if the command executed without error
     */
    public boolean sendKeyEvent(int keyCode) {
        requireOrdinaryScreen();
        // Session log: "System Key Failed to execute enter" — an app can't run `input keyevent` (shell only).
        // Enter is the keyboard's own action (search / send / go) on the focused text field (Android 11+).
        if (keyCode == android.view.KeyEvent.KEYCODE_ENTER && pressImeEnter()) return true;
        try {
            Process process = Runtime.getRuntime().exec(
                    new String[]{"input", "keyevent", String.valueOf(keyCode)});
            int exitCode = process.waitFor();
            return exitCode == 0;
        } catch (Exception e) {
            XLog.e(TAG, "Failed to send key event: " + keyCode, e);
            return false;
        }
    }

    /** Presses the keyboard's action key (search / send / go / done) on the focused text field. */
    public boolean pressImeEnter() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false;
        try {
            android.view.accessibility.AccessibilityNodeInfo focused = findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused == null) {
                android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null) focused = root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT);
            }
            if (focused == null) return false;
            boolean ok = focused.performAction(
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            XLog.i(TAG, "ime enter on focused field: " + ok);
            return ok;
        } catch (Exception e) {
            XLog.w(TAG, "ime enter failed: " + e.getMessage());
            return false;
        }
    }

    // ======================== App Launch ========================

    /**
     * Opens an app by its package name.
     */
    public boolean openApp(String packageName) {
        requireOrdinaryScreen();
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
            if (intent == null) {
                XLog.e(TAG, "Cannot resolve launch intent for " + packageName);
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            XLog.e(TAG, "Failed to open app: " + packageName, e);
            return false;
        }
    }
}
