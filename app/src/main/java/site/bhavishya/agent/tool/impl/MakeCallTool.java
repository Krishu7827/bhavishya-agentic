// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.tool.impl;

import site.bhavishya.agent.tool.BaseTool;
import site.bhavishya.agent.tool.ToolParameter;
import site.bhavishya.agent.tool.ToolResult;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Call a contact by name or number: a WhatsApp voice or video call, or the phone dialer.
 */
public class MakeCallTool extends BaseTool {

    @Override
    public String getName() { return "make_call"; }

    @Override
    public String getDisplayName() { return "Make Call"; }

    @Override
    public String getDescriptionEN() {
        return "Call a person by name or number. app=WhatsApp (with video=true for a video call) finds them with "
                + "WhatsApp's own search, handles spelling differences, lets the user choose, and starts the call. "
                + "Without app it opens the phone dialer. Never ask for a number or permission first.";
    }

    @Override
    public String getDescriptionCN() { return getDescriptionEN(); }

    @Override
    public List<ToolParameter> getParameters() {
        return Arrays.asList(
                new ToolParameter("contact", "string", "Contact name (e.g. 'Mom', 'John') or phone number", true),
                new ToolParameter("app", "string", "WhatsApp, or phone (default)", false),
                new ToolParameter("video", "boolean", "WhatsApp video call", false)
        );
    }

    @Override
    public ToolResult execute(Map<String, Object> params) {
        String contact = requireString(params, "contact").trim();
        boolean video = optionalBoolean(params, "video", false);
        if (video || optionalString(params, "app", "").toLowerCase(java.util.Locale.ROOT).contains("whats")) {
            return ContactActions.callWhatsApp(video, contact);
        }
        return ContactActions.callPhone(contact);
    }
}
