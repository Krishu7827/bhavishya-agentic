// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.service;

import android.content.ComponentName;
import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.app.Notification;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import site.bhavishya.agent.utils.ContactMatchUtils;
import site.bhavishya.agent.utils.KVUtils;
import site.bhavishya.agent.utils.XLog;

import java.util.Set;
import java.util.HashSet;

/**
 * Listens for ALL notifications (including updates to existing ones).
 * Routes messaging notifications to AutoReplyManager.
 *
 * Unlike AccessibilityService's TYPE_NOTIFICATION_STATE_CHANGED, this fires
 * reliably on notification updates — fixing the bug where WhatsApp updates
 * an existing notification instead of creating a new one.
 *
 * Also provides cancelNotification() to dismiss notifications after replying,
 * ensuring the next message triggers a fresh notification event.
 *
 * Requires: Settings → Notification Access → Bhavishya enabled.
 */
public class BhavishyaNotificationListener extends NotificationListenerService {

    private static final String TAG = "BhavishyaNotifListener";
    private static BhavishyaNotificationListener instance;

    private static final Set<String> MESSAGING_APPS = new HashSet<>();
    static {
        MESSAGING_APPS.add("com.whatsapp");
        MESSAGING_APPS.add("org.telegram.messenger");
        MESSAGING_APPS.add("com.google.android.apps.messaging");
        MESSAGING_APPS.add("jp.naver.line.android");
        MESSAGING_APPS.add("com.tencent.mm");
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        KVUtils.INSTANCE.noteNotificationListenerConnected();
        XLog.i(TAG, "Notification listener connected");
        ForegroundService.Companion.syncToBackgroundState(this);
        maybeReturnToAppAfterPermissionFlow();
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        instance = null;
        KVUtils.INSTANCE.noteNotificationListenerDisconnected();
        XLog.i(TAG, "Notification listener disconnected");
        ForegroundService.Companion.syncToBackgroundState(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        AutoReplyManager autoReply = AutoReplyManager.getInstance();
        // The phone's own SMS app differs by maker, so it is looked up, not listed.
        // Q180/Q190: one-time codes from any app (SMS, Messages, the shop's own app) for the user's own logins.
        try {
            Notification n0 = sbn.getNotification();
            if (n0 != null && n0.extras != null && !pkg.equals(getPackageName())) {
                OtpWatch.INSTANCE.onNotification(pkg, String.valueOf(n0.extras.getCharSequence(Notification.EXTRA_TITLE, "")),
                        String.valueOf(n0.extras.getCharSequence(Notification.EXTRA_TEXT, "")));
            }
        } catch (Exception ignored) { }
        if (!MESSAGING_APPS.contains(pkg) && !(autoReply.isEnabled() && pkg.equals(AutoReplyManager.smsPackage()))) return;

        Notification notification = sbn.getNotification();
        if (notification == null || notification.extras == null) return;

        Bundle extras = notification.extras;
        // Many apps send styled text; getString() would silently return "" for it.
        String title = String.valueOf(extras.getCharSequence(Notification.EXTRA_TITLE, ""));
        String text = String.valueOf(extras.getCharSequence(Notification.EXTRA_TEXT, ""));

        if (title.isEmpty() || text.isEmpty()) return;

        XLog.d(TAG, "Notification from " + pkg + ": title='" + title + "' text='" + text + "'");

        boolean summary = (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
        boolean whatsApp = "com.whatsapp".equals(pkg);
        if (summary && !whatsApp) return;
        // Q169: a group is a target like a contact, matched by the group's name. Its notification title is
        // "Group: Sender" or "Group (3 messages): Sender"; the conversation title is the group's own name.
        boolean groupChat = extras.getBoolean("android.isGroupConversation", false);
        if (groupChat) {
            CharSequence conv = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
            String group = conv != null && conv.length() > 0 ? conv.toString()
                    : (title.contains(": ") ? title.substring(0, title.indexOf(": ")) : title);
            String sender = title.contains(": ") ? title.substring(title.indexOf(": ") + 2) : "";
            title = AutoReplyManager.cleanTitle(group);
            if (!sender.isEmpty() && !text.startsWith(sender + ":")) text = sender + ": " + text;
        }
        if (!summary) AutoReplyManager.noteSender(pkg, title);
        NotificationReply reply = summary || !autoReply.isEnabled() ? null : NotificationReply.from(notification);
        if (reply != null && reply.newestIsOwn) return;

        // Route to AutoReplyManager
        autoReply.onNotificationReceived(pkg, title, text, reply);
    }

    /**
     * Dismiss all notifications from a specific package.
     * Called after replying so the next message triggers a fresh notification.
     */
    public static void dismissNotifications(String packageName, String contact) {
        BhavishyaNotificationListener listener = instance;
        if (listener == null) {
            XLog.w(TAG, "Cannot dismiss notifications — listener not connected");
            return;
        }
        try {
            StatusBarNotification[] active = listener.getActiveNotifications();
            if (active == null) return;
            int dismissed = 0;
            for (StatusBarNotification sbn : active) {
                CharSequence title = sbn.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE);
                // Only this chat: other people's unread notifications stay.
                if (sbn.getPackageName().equals(packageName) && title != null && ContactMatchUtils.matchesCandidate(
                        title.toString(), ContactMatchUtils.buildNormalizedAliases(contact),
                        ContactMatchUtils.buildDigitAliases(contact))) {
                    listener.cancelNotification(sbn.getKey());
                    dismissed++;
                }
            }
            XLog.i(TAG, "Dismissed " + dismissed + " notifications from " + packageName);
        } catch (Exception e) {
            XLog.w(TAG, "Failed to dismiss notifications", e);
        }
    }

    public static boolean isConnected() {
        return instance != null;
    }

    public static boolean isEnabledInSettings(Context context) {
        try {
            String enabledListeners = Settings.Secure.getString(
                    context.getContentResolver(),
                    "enabled_notification_listeners");
            if (enabledListeners == null || enabledListeners.isEmpty()) return false;
            String myListener = new ComponentName(context, BhavishyaNotificationListener.class).flattenToString();
            return enabledListeners.contains(myListener);
        } catch (Exception e) {
            XLog.e(TAG, "Failed to check notification listener settings", e);
            return false;
        }
    }

    public static boolean awaitConnected(long timeoutMs) {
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
     * Get all active notifications. Used by GetNotificationsTool.
     * Returns null if listener is not connected.
     */
    public static StatusBarNotification[] getActiveNotificationList() {
        BhavishyaNotificationListener listener = instance;
        if (listener == null) return null;
        try {
            return listener.getActiveNotifications();
        } catch (Exception e) {
            XLog.w(TAG, "Failed to get active notifications", e);
            return null;
        }
    }

    private void maybeReturnToAppAfterPermissionFlow() {
        boolean pendingReturn;
        try {
            pendingReturn = KVUtils.INSTANCE.consumePendingNotificationAccessReturn(120_000L);
        } catch (Exception e) {
            XLog.w(TAG, "Failed to read pending notification access return flag", e);
            return;
        }
        if (!pendingReturn) {
            return;
        }

        XLog.i(TAG, "Completing pending notification access return");
        Handler mainHandler = new Handler(Looper.getMainLooper());
        mainHandler.postDelayed(() -> {
            try {
                // Back to the screen that asked (chat or settings).
                startActivity(site.bhavishya.agent.AppCapabilityCoordinator.returnIntent(this));
            } catch (Exception e) {
                XLog.w(TAG, "Could not bring app to foreground after listener connected", e);
            }
        }, 400);
    }
}
