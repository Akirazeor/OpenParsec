package com.example.parsecdemo;

/**
 * 垂直鼠标滚轮条的纯数学交互与布局计算，供视图绘制和无 Android SDK 回归测试共用。
 */
final class ScrollWheelLogic {
    /** 与 ClientGLSurface / MouseButtonRow 一致：每 8px 滑动触发 1 格主机滚轮。 */
    static final float SCROLL_PX_PER_TICK = 8f;
    static final float EDGE_HOLD_RATIO = 0.78f;
    static final long TAP_MAX_MS = 220L;
    static final float FAB_TOP_FRACTION = 1f / 3f;
    static final int BAR_WIDTH_DP = 42;
    static final int BAR_PREFERRED_HEIGHT_DP = 108;
    static final int BAR_MIN_HEIGHT_DP = 56;
    static final int FAB_SIZE_DP = 56;
    static final int KEYBOARD_SIZE_DP = 48;
    static final int GAP_DP = 12;

    private ScrollWheelLogic() {}

    static final class BarPlacement {
        int topPx;
        int heightPx;
        int rightMarginPx;
        boolean visible;
    }

    /** 维护单次手势中的滚轮刻度累计、滑块偏移及边缘持续连滚方向。 */
    static final class TrackState {
        private final float tapSlopPx;
        private boolean active;
        private float downY;
        private float lastY;
        private long downTimeMs;
        private float accumY;
        private boolean scrolled;
        private float thumbOffsetNorm;
        private int edgeHoldDirection;

        TrackState(float tapSlopPx) {
            this.tapSlopPx = tapSlopPx;
        }

        void onDown(float localY, float rawY, long timeMs, float heightPx) {
            active = true;
            downY = rawY;
            lastY = rawY;
            downTimeMs = timeMs;
            accumY = 0f;
            scrolled = false;
            updateThumb(localY, heightPx);
        }

        /** 处理拖动位移，返回本次应发出的滚轮格数（向上滑为正、向下滑为负）。 */
        int onMove(float localY, float rawY, float heightPx) {
            if (!active) return 0;
            float dy = rawY - lastY;
            lastY = rawY;
            // rawY 向下增大、向上减小；Parsec 实机正值向上滚、负值向下滚，因此累积 -dy。
            accumY -= dy;
            updateThumb(localY, heightPx);

            int ticks = (int) (accumY / SCROLL_PX_PER_TICK);
            if (ticks != 0) {
                accumY -= ticks * SCROLL_PX_PER_TICK;
                scrolled = true;
            }
            return ticks;
        }

        /** 结束手势；若未触发拖动刻度且短按在上下半区，返回单步微调刻度（上半区 +1，下半区 -1）。 */
        int onUp(float localY, long timeMs, float heightPx) {
            if (!active) return 0;
            boolean isQuickTap = !scrolled
                    && Math.abs(lastY - downY) <= tapSlopPx
                    && (timeMs - downTimeMs) <= TAP_MAX_MS;
            reset();
            if (!isQuickTap || heightPx <= 0f) return 0;
            return localY < heightPx * 0.5f ? 1 : -1;
        }

        void reset() {
            active = false;
            accumY = 0f;
            scrolled = false;
            thumbOffsetNorm = 0f;
            edgeHoldDirection = 0;
        }

        boolean isActive() { return active; }
        float thumbOffsetNorm() { return thumbOffsetNorm; }
        int edgeHoldDirection() { return edgeHoldDirection; }

        private void updateThumb(float localY, float heightPx) {
            if (heightPx <= 0f) {
                thumbOffsetNorm = 0f;
                edgeHoldDirection = 0;
                return;
            }
            float center = heightPx * 0.5f;
            float norm = (localY - center) / center;
            thumbOffsetNorm = Math.max(-1f, Math.min(1f, norm));
            if (thumbOffsetNorm <= -EDGE_HOLD_RATIO) edgeHoldDirection = 1;
            else if (thumbOffsetNorm >= EDGE_HOLD_RATIO) edgeHoldDirection = -1;
            else edgeHoldDirection = 0;
        }
    }

    /** 计算滚轮条位于右侧悬浮菜单与键盘按钮之间的精确布局区域。 */
    static void computeBarPlacement(
            BarPlacement out,
            int rootHeight,
            int bottomInsetMargin,
            boolean showKeyboardButton,
            int cutoutSafeRightPx,
            float density) {
        int barW = Math.round(BAR_WIDTH_DP * density);
        int prefH = Math.round(BAR_PREFERRED_HEIGHT_DP * density);
        int minH = Math.round(BAR_MIN_HEIGHT_DP * density);
        int fabSize = Math.round(FAB_SIZE_DP * density);
        int kbSize = Math.round(KEYBOARD_SIZE_DP * density);
        int gap = Math.round(GAP_DP * density);
        int edgePad = Math.round(16 * density);

        // 与右侧 48dp 键盘按钮水平居中对齐。
        out.rightMarginPx = edgePad + cutoutSafeRightPx + Math.max(0, (kbSize - barW) / 2);

        if (rootHeight <= 0) {
            out.visible = false;
            out.topPx = 0;
            out.heightPx = 0;
            return;
        }
        int topLimit = Math.round(rootHeight * FAB_TOP_FRACTION) + fabSize + gap;
        int bottomReserve = showKeyboardButton ? kbSize + gap : gap;
        int bottomLimit = rootHeight - bottomInsetMargin - bottomReserve;
        int avail = bottomLimit - topLimit;
        if (avail < minH) {
            out.visible = false;
            out.topPx = 0;
            out.heightPx = 0;
            return;
        }
        out.visible = true;
        out.heightPx = Math.min(prefH, avail);
        // 偏上贴靠区间 1/3 处，落点契合右侧菜单下方与键盘上方之间的顺手拇指区。
        out.topPx = topLimit + Math.round((avail - out.heightPx) / 3f);
    }
}
