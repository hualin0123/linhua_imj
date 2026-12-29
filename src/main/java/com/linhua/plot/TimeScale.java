package com.linhua.plot;

/**
 * 时间轴显示换算（纯函数，仅用于绘图层，不改变底层秒制数据）。
 *
 * <p>委托通用引擎 {@link AxisScale}：{@link #forSpan(double)} 面向长时程测量（s/min/h/d），
 * {@link #forPulseSpan(double)} 面向超短脉冲测量（fs/ps/ns）。两者均按整齐刻度步长决定单位，
 * 按全量跨度锁定一次，交互缩放不会导致单位跳变。</p>
 */
public final class TimeScale {

    /** 秒 → 显示单位的换算因子。 */
    public final double factor;
    /** 显示单位：s / min / h / d 或 fs / ps / ns。 */
    public final String unit;
    /** 换算后刻度的小数位（0–2）。 */
    public final int decimals;
    /** 原始步长（秒）。 */
    public final double stepSeconds;
    /** 换算后刻度步长（显示单位）。 */
    public final double tickStep;
    private final String labelPrefix;

    private TimeScale(AxisScale.Scale s) {
        this.factor = s.factor;
        this.unit = s.unit;
        this.decimals = s.decimals;
        this.stepSeconds = s.stepBase;
        this.tickStep = s.tickStep;
        this.labelPrefix = s.labelPrefix;
    }

    /** 长时程时间跨度（秒）→ s / min / h / d；跨度非法或为 0 时回落为秒。 */
    public static TimeScale forSpan(double spanSeconds) {
        return new TimeScale(AxisScale.ELAPSED.forSpan(spanSeconds));
    }

    /** 超短脉冲时间跨度（秒）→ fs / ps / ns；跨度非法或为 0 时回落为 fs。 */
    public static TimeScale forPulseSpan(double spanSeconds) {
        return new TimeScale(AxisScale.PULSE.forSpan(spanSeconds));
    }

    static double chooseStep(double spanSeconds) {
        return AxisScale.ELAPSED.chooseStep(spanSeconds);
    }

    static int decimalsFor(double scaledStep) {
        return AxisScale.decimalsFor(scaledStep);
    }

    /** 秒 → 显示单位。 */
    public double scale(double seconds) {
        return seconds * factor;
    }

    /** 轴标题，遵循「单位写在标题里」的约定（如 Time / min）。 */
    public String axisLabel() {
        return labelPrefix + " / " + unit;
    }
}
