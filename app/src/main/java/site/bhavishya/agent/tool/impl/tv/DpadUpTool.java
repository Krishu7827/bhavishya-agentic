// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.tool.impl.tv;

import android.view.KeyEvent;

import site.bhavishya.agent.BhavishyaApplication;
import site.bhavishya.agent.R;

public class DpadUpTool extends BaseKeyTool {

    @Override
    public String getName() {
        return "dpad_up";
    }

    @Override
    public String getDisplayName() {
        return BhavishyaApplication.Companion.getInstance().getString(R.string.tool_name_dpad_up);
    }

    @Override
    public String getDescriptionEN() {
        return "Press the D-pad Up button on the remote. Moves focus to the element above the currently focused one.";
    }

    @Override
    public String getDescriptionCN() {
        return "Press the remote control up directional key. Moves focus to the element above the currently focused element.";
    }

    @Override
    protected int getKeyCode() {
        return KeyEvent.KEYCODE_DPAD_UP;
    }

    @Override
    protected String getKeyLabel() {
        return "D-pad Up";
    }
}
