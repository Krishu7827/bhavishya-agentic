// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.service;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.core.app.NotificationCompat;

import site.bhavishya.agent.utils.XLog;

import java.util.ArrayList;
import java.util.List;

/**
 * The "Reply" box of a message notification. Sending through it needs no app on screen and
 * no unlock, so it works for any SMS app whatever its layout looks like.
 */
final class NotificationReply {
    private static final String TAG = "NotificationReply";

    private final Notification.Action action;
    /** Recent messages from the notification as "them: …" / "me: …" lines; may be empty. */
    final String history;
    /** The newest message in the notification is one we sent. */
    final boolean newestIsOwn;
    final boolean group;

    private NotificationReply(Notification.Action action, String history, boolean newestIsOwn, boolean group) {
        this.group = group;
        this.action = action;
        this.history = history;
        this.newestIsOwn = newestIsOwn;
    }

    /** Null when the notification has no free-text reply action. */
    static NotificationReply from(Notification notification) {
        List<Notification.Action> actions = new ArrayList<>();
        if (notification.actions != null) {
            for (Notification.Action a : notification.actions) actions.add(a);
        }
        actions.addAll(new Notification.WearableExtender(notification).getActions());
        Notification.Action found = null;
        for (Notification.Action a : actions) {
            if (!acceptsText(a)) continue;
            boolean isReply = a.getSemanticAction() == Notification.Action.SEMANTIC_ACTION_REPLY;
            if (found == null || isReply) found = a;
            if (isReply) break;
        }
        if (found == null) return null;

        StringBuilder history = new StringBuilder();
        boolean newestIsOwn = false;
        NotificationCompat.MessagingStyle style =
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
        if (style != null) {
            List<NotificationCompat.MessagingStyle.Message> messages = style.getMessages();
            for (int i = Math.max(0, messages.size() - 10); i < messages.size(); i++) {
                NotificationCompat.MessagingStyle.Message m = messages.get(i);
                newestIsOwn = m.getPerson() == null;
                history.append(newestIsOwn ? "me" : "them").append(": \"").append(m.getText()).append("\"\n");
            }
        }
        boolean group = notification.extras != null
                && notification.extras.getBoolean(NotificationCompat.EXTRA_IS_GROUP_CONVERSATION, false);
        return new NotificationReply(found, history.toString(), newestIsOwn, group);
    }

    private static boolean acceptsText(Notification.Action a) {
        if (a.actionIntent == null || a.getRemoteInputs() == null) return false;
        for (RemoteInput input : a.getRemoteInputs()) {
            if (input.getAllowFreeFormInput()) return true;
        }
        return false;
    }

    boolean send(Context context, String text) {
        try {
            Bundle results = new Bundle();
            for (RemoteInput input : action.getRemoteInputs()) results.putCharSequence(input.getResultKey(), text);
            Intent intent = new Intent();
            RemoteInput.addResultsToIntent(action.getRemoteInputs(), intent, results);
            action.actionIntent.send(context, 0, intent);
            return true;
        } catch (PendingIntent.CanceledException e) {
            XLog.w(TAG, "Reply action expired", e);
            return false;
        }
    }
}
