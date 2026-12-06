// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.service;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import site.bhavishya.agent.utils.ChatNoiseFilterUtils;
import site.bhavishya.agent.utils.ContactMatchUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Reads an open messaging app to notice new messages, because apps post no notification
 * for what is already on screen.
 */
final class ChatScreenReader {
    static final char INCOMING = '<';
    static final char OUTGOING = '>';

    private ChatScreenReader() {}

    /**
     * Visible messages of the open chat, top to bottom, each prefixed with its direction.
     * Null while the user is scrolled away from the newest message.
     */
    static List<String> messages(AccessibilityNodeInfo root) {
        Rect screen = new Rect();
        root.getBoundsInScreen(screen);
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        int[] composerTop = {screen.bottom};
        if (!collect(root, screen, nodes, composerTop)) return null;
        List<Object[]> found = new ArrayList<>();
        int toolbarBottom = screen.top + screen.height() / 8;
        for (AccessibilityNodeInfo node : nodes) {
            Rect b = new Rect();
            node.getBoundsInScreen(b);
            if (b.top < toolbarBottom || b.bottom > composerTop[0]) continue;
            String text = node.getText().toString();
            if (ChatNoiseFilterUtils.isLikelyNonMessageLabel(b, screen, text)) continue;
            char side = b.left - screen.left < screen.right - b.right ? INCOMING : OUTGOING;
            found.add(new Object[]{b.top, side + text});
        }
        Collections.sort(found, (x, y) -> Integer.compare((Integer) x[0], (Integer) y[0]));
        List<String> out = new ArrayList<>(found.size());
        for (Object[] item : found) out.add((String) item[1]);
        return out;
    }

    /** What was added below the previously seen messages. Empty when that cannot be told. */
    static List<String> appended(List<String> before, List<String> now) {
        for (int length = Math.min(before.size(), now.size()); length > 0; length--) {
            List<String> tail = before.subList(before.size() - length, before.size());
            for (int start = 0; start + length <= now.size(); start++) {
                if (now.subList(start, start + length).equals(tail)) {
                    return now.subList(start + length, now.size());
                }
            }
        }
        return Collections.emptyList();
    }

    /** In a chat list: {row signature, preview, "unread" or ""} for the contact's row, or null. */
    static String[] listRow(AccessibilityNodeInfo root, Set<String> aliases, Set<String> digits) {
        AccessibilityNodeInfo name = findName(root, aliases, digits);
        if (name == null) return null;
        AccessibilityNodeInfo row = name;
        while (row != null && !row.isClickable()) row = row.getParent();
        if (row == null) return null;
        List<String> labels = new ArrayList<>();
        collectLabels(row, labels);
        if (labels.size() > 12) return null; // not a single row
        boolean unread = false;
        String preview = "";
        for (String label : labels) {
            String lower = label.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("unread") || label.matches("\\d{1,3}")) {
                unread = true;
            } else if (!ContactMatchUtils.matchesIdentity(label, aliases, digits)
                    && !ChatNoiseFilterUtils.isLikelyTimestampLike(label) && label.length() > preview.length()) {
                preview = label;
            }
        }
        return new String[]{String.join("|", labels), preview, unread ? "unread" : ""};
    }

    private static boolean collect(AccessibilityNodeInfo node, Rect screen, List<AccessibilityNodeInfo> out,
                                   int[] composerTop) {
        if (node == null || !node.isVisibleToUser()) return true;
        Rect b = new Rect();
        node.getBoundsInScreen(b);
        if (node.isEditable()) {
            if (b.top > screen.top + screen.height() / 3) composerTop[0] = Math.min(composerTop[0], b.top);
            return true;
        }
        // A tall list that can still scroll forward means newer messages are below the view.
        if (node.isScrollable() && b.height() > screen.height() / 3
                && node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)) {
            return false;
        }
        if (node.getText() != null && node.getText().length() > 0) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            if (!collect(node.getChild(i), screen, out, composerTop)) return false;
        }
        return true;
    }

    private static AccessibilityNodeInfo findName(AccessibilityNodeInfo node, Set<String> aliases, Set<String> digits) {
        if (node == null || !node.isVisibleToUser() || node.isEditable()) return null;
        if (node.getText() != null && ContactMatchUtils.matchesIdentity(node.getText().toString(), aliases, digits)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findName(node.getChild(i), aliases, digits);
            if (found != null) return found;
        }
        return null;
    }

    private static void collectLabels(AccessibilityNodeInfo node, List<String> out) {
        if (node == null) return;
        CharSequence value = node.getText() != null ? node.getText() : node.getContentDescription();
        if (value != null && value.length() > 0) out.add(value.toString());
        for (int i = 0; i < node.getChildCount(); i++) collectLabels(node.getChild(i), out);
    }
}
