package com.pocketos.vd;

// Callback from the Shizuku service (shell uid): raw mouse events read from /dev/input.
oneway interface IMouseListener {
    void onMouse(int dx, int dy, int buttons, int wheel);
}
