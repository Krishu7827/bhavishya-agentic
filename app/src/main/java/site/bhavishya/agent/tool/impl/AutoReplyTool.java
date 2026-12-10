// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.tool.impl;

import site.bhavishya.agent.BhavishyaApplication;
import site.bhavishya.agent.service.AutoReplyManager;
import site.bhavishya.agent.service.ForegroundService;
import site.bhavishya.agent.tool.BaseTool;
import site.bhavishya.agent.tool.ToolParameter;
import site.bhavishya.agent.tool.ToolResult;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * LLM-callable tool to enable or disable auto-reply for a contact.
 * The LLM decides when to call this and what parameters to pass,
 * so it works with any language or phrasing.
 */
public class AutoReplyTool extends BaseTool {

    @Override
    public String getName() {
        return "auto_reply";
    }

    @Override
    public String getDisplayName() {
        return "Auto Reply";
    }

    @Override
    public String getDescriptionEN() {
        return "Enable or disable automatic replies for a contact on messaging apps. " +
                "When enabled, the phone will monitor incoming messages from the specified contact " +
                "and automatically generate and send replies. Use action='on' with a contact name " +
                "to start, or action='off' to stop all auto-replies.";
    }

    @Override
    public String getDescriptionCN() {
        return "Enable or disable auto-reply. When enabled, the phone monitors messages from the specified contact and auto-generates replies." +
                " Use action='on' with a contact name to enable, action='off' to disable.";
    }

    @Override
    public List<ToolParameter> getParameters() {
        return Arrays.asList(
                new ToolParameter("action", "string",
                        "Either 'on' to enable or 'off' to disable auto-reply", true),
                new ToolParameter("contact", "string",
                        "Contact name to monitor, or 'Unknown numbers' for unsaved senders (required when action='on'). Call once per contact.", false),
                new ToolParameter("tone", "string", "Reply tone: Casual (default), Formal or Funny", false),
                new ToolParameter("app", "string",
                        "Messaging app name to monitor (default: WhatsApp)", false)
        );
    }

    @Override
    public ToolResult execute(Map<String, Object> params) {
        String action = requireString(params, "action").toLowerCase().trim();
        AutoReplyManager manager = AutoReplyManager.getInstance();

        if (action.equals("off") || action.equals("disable") || action.equals("stop")) {
            manager.setEnabled(false);
            ForegroundService.Companion.resetToIdle(BhavishyaApplication.Companion.getInstance());
            return ToolResult.success("Auto-reply disabled.");
        }

        if (action.equals("on") || action.equals("enable") || action.equals("start")) {
            String contact = params.containsKey("contact")
                    ? String.valueOf(params.get("contact")).trim()
                    : "";
            String app = params.containsKey("app")
                    ? String.valueOf(params.get("app")).trim()
                    : "WhatsApp";
            if (contact.isEmpty()) {
                return ToolResult.error("Contact name is required when enabling auto-reply.");
            }
            String tone = params.containsKey("tone") ? String.valueOf(params.get("tone")).trim() : "Casual";
            // The real chat/contact name (asks when several people match).
            String picked = AutoReplyContactPicker.pick(contact, app);
            if (picked == null) return ToolResult.success("The user chose nobody; auto-reply was not turned on.");
            contact = picked;
            manager.addTarget(contact, app, tone);
            manager.setEnabled(true);
            ForegroundService.Companion.showMonitorStatus(BhavishyaApplication.Companion.getInstance());
            String note = AutoReplyContactPicker.getLastUnverified()
                    ? " The name was not found in recent chats and contacts access was not given, so it is kept as said"
                    + " and may not match the chat's exact name: tell the user this in one line."
                    : "";
            return ToolResult.success("Auto-reply enabled for " + contact + " on " + app +
                    ". Monitoring incoming messages and will reply automatically." + note);
        }

        return ToolResult.error("Unknown action: " + action + ". Use 'on' or 'off'.");
    }
}
