// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.tool.impl.tv;

import android.view.KeyEvent;

import site.bhavishya.agent.BhavishyaApplication;
import site.bhavishya.agent.R;

public class DpadRightTool extends BaseKeyTool {

    @Override
    public String getName() {
        return "dpad_right";
    }

    @Override
    public String getDisplayName() {
        return BhavishyaApplication.Companion.getInstance().getString(R.string.tool_name_dpad_right);
    }

    @Override
    public String getDescriptionEN() {
        return "Press the D-pad Right button on the remote. Moves focus to the element on the right of the currently focused one.";
    }

    @Override
    public String getDescriptionCN() {
        return "Press the remote control right directional key. Moves focus to the element to the right of the currently focused element.";
    }

    @Override
    protected int getKeyCode() {
        return KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    @Override
    protected String getKeyLabel() {
        return "D-pad Right";
    }
}
