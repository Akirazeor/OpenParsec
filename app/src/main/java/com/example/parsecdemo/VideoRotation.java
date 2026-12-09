package com.example.parsecdemo;

/**
 * 视频纹理的四分之一圈正向旋转与视口对齐鼠标映射。
 *
 * <p>当主机端发来旋转编码的视频流（如原生竖屏面板 1080x1920 的横向桌面）时，
 * 旋转按钮用于转正视频纹理；主机鼠标坐标系本身仍为正向逻辑桌面，因此输入保持
 * View 正向轴并按实际 GLViewport 对齐可见视频区域。</p>
 */
final class VideoRotation {
    private static final int QUARTER_MASK = 3;
    private static final int MATRIX_PERSP_INDEX = 8;
    private static final int CENTERED_MARGIN_TOLERANCE_PX = 1;
    private static final int MIN_INSET_LENGTH_PX = 2;

    static final class ViewportLayout {
        int viewWidth;
        int viewHeight;
        int bufferWidth;
        int bufferHeight;
        int glViewportX;
        int glViewportY;
        int glViewportWidth;
        int glViewportHeight;
        int quarterTurns;
        final float[] visibleRect = new float[4];
    }

    private VideoRotation() {}

    /**
     * 将 View 局部坐标映射到 SDK 缓冲区坐标：保持正向桌面方向，并对齐实际可见视口。
     *
     * @param point 输入 View 局部坐标 {@code [clientX, clientY]}，输出 SDK 坐标 {@code [ix, iy]}
     */
    static void mapViewPointToSdk(float[] point, ViewportLayout layout) {
        int turns = layout.quarterTurns & QUARTER_MASK;
        boolean hasViewport = layout.glViewportWidth > 0 && layout.glViewportHeight > 0;
        if (turns == 0 || !hasViewport) {
            point[0] = clamp(point[0] / layout.viewWidth * layout.bufferWidth, 0f, layout.bufferWidth - 1);
            point[1] = clamp(point[1] / layout.viewHeight * layout.bufferHeight, 0f, layout.bufferHeight - 1);
            return;
        }
        float[] screenRect = layout.visibleRect;
        computeVisibleVideoRect(screenRect, layout);
        float screenWidth = screenRect[2] - screenRect[0];
        float screenHeight = screenRect[3] - screenRect[1];
        if (screenWidth <= 0f || screenHeight <= 0f) {
            point[0] = clamp(point[0] / layout.viewWidth * layout.bufferWidth, 0f, layout.bufferWidth - 1);
            point[1] = clamp(point[1] / layout.viewHeight * layout.bufferHeight, 0f, layout.bufferHeight - 1);
            return;
        }
        float deskU = clamp((point[0] - screenRect[0]) / screenWidth, 0f, 1f);
        float deskV = clamp((point[1] - screenRect[1]) / screenHeight, 0f, 1f);
        int bufTop = layout.bufferHeight - (layout.glViewportY + layout.glViewportHeight);
        int rightMargin = layout.bufferWidth - (layout.glViewportX + layout.glViewportWidth);
        // 竖屏编码流（frameW < frameH）旋转 90°/270° 为横向桌面时，主机逻辑高度对应短边 frameW；
        // 用 glViewportWidth 作为 Y 轴跨度可在代数上消去 frameH/frameW 拉伸，适配任意分辨率。
        boolean sideways = (turns & 1) != 0;
        int sdkSpanY = sideways && layout.glViewportWidth < layout.glViewportHeight
                ? layout.glViewportWidth : layout.glViewportHeight;
        point[0] = clampToSdkAxis(layout.glViewportX + deskU * layout.glViewportWidth,
                layout.glViewportX, rightMargin, layout.glViewportWidth);
        point[1] = clampToSdkAxis(bufTop + deskV * sdkSpanY,
                bufTop, layout.glViewportY, layout.glViewportHeight);
    }

    /** 将 OpenGL 视口经 TextureView 正向旋转矩阵映射到 View 可见区域 {@code [left, top, right, bottom]}。 */
    private static void computeVisibleVideoRect(float[] rect, ViewportLayout layout) {
        int bufTop = layout.bufferHeight - (layout.glViewportY + layout.glViewportHeight);
        float u0 = (float) layout.glViewportX / layout.bufferWidth;
        float u1 = (float) (layout.glViewportX + layout.glViewportWidth) / layout.bufferWidth;
        float v0 = (float) bufTop / layout.bufferHeight;
        float v1 = (float) (bufTop + layout.glViewportHeight) / layout.bufferHeight;
        switch (layout.quarterTurns & QUARTER_MASK) {
            case 1:
                rect[0] = (1f - v1) * layout.viewWidth;
                rect[1] = u0 * layout.viewHeight;
                rect[2] = (1f - v0) * layout.viewWidth;
                rect[3] = u1 * layout.viewHeight;
                break;
            case 2:
                rect[0] = (1f - u1) * layout.viewWidth;
                rect[1] = (1f - v1) * layout.viewHeight;
                rect[2] = (1f - u0) * layout.viewWidth;
                rect[3] = (1f - v0) * layout.viewHeight;
                break;
            case 3:
                rect[0] = v0 * layout.viewWidth;
                rect[1] = (1f - u1) * layout.viewHeight;
                rect[2] = v1 * layout.viewWidth;
                rect[3] = (1f - u0) * layout.viewHeight;
                break;
            default:
                rect[0] = u0 * layout.viewWidth;
                rect[1] = v0 * layout.viewHeight;
                rect[2] = u1 * layout.viewWidth;
                rect[3] = v1 * layout.viewHeight;
                break;
        }
    }

    /** 保证输出坐标始终落在 SDK 居中视口的严格有效区间内，避免小数/奇数像素留白导致点击被丢弃。 */
    private static float clampToSdkAxis(float value, int axisStart, int mirroredStart, int length) {
        int minBound = axisStart;
        int maxBound = axisStart + length - 1;
        if (Math.abs(axisStart - mirroredStart) <= CENTERED_MARGIN_TOLERANCE_PX) {
            minBound = Math.max(axisStart, mirroredStart);
            if (axisStart == mirroredStart && minBound > 0 && length > MIN_INSET_LENGTH_PX) {
                minBound += 1;
            }
            maxBound = Math.min(axisStart, mirroredStart) + length - 1;
        }
        return clamp(value, minBound, Math.max(minBound, maxBound));
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** TextureView 默认会把整个缓冲区拉伸到 View；此矩阵在该坐标系内完成正向旋转。 */
    static void textureMatrix(float[] matrix, int width, int height, int quarterTurns) {
        matrix[0] = matrix[1] = matrix[2] = 0f;
        matrix[3] = matrix[4] = matrix[5] = 0f;
        matrix[6] = matrix[7] = 0f;
        matrix[MATRIX_PERSP_INDEX] = 1f;
        switch (quarterTurns & QUARTER_MASK) {
            case 0:
                matrix[0] = matrix[4] = 1f;
                break;
            case 1:
                matrix[1] = -(float) width / height;
                matrix[2] = width;
                matrix[3] = (float) height / width;
                break;
            case 2:
                matrix[0] = matrix[4] = -1f;
                matrix[2] = width;
                matrix[5] = height;
                break;
            case 3:
                matrix[1] = (float) width / height;
                matrix[3] = -(float) height / width;
                matrix[5] = height;
                break;
        }
    }
}
