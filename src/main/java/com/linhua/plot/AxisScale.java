package com.linhua.plot;

/**
 * 通用「整齐刻度步长决定单位」的坐标轴换算引擎（纯函数，仅用于绘图层，不改变底层数据）。
 *
 * <p>按数据跨度从候选步长表中选出使刻度数落在 [minTicks, maxTicks] 的最大步长，
 * 再由该步长决定显示单位、换算因子、刻度步长与小数位。单位切换是「刻度数字可读性」的结果，
 * 而非固定时长/量程阈值；按全量范围锁定一次，交互缩放不会导致单位跳变。</p>
 *
 * <p>内置两套时间配置：{@link #ELAPSED}（长时程 s/min/h/d）与 {@link #PULSE}
 * （超短脉冲 fs/ps/ns）；如需其他量纲可按同样方式构造配置。</p>
 */
public final class AxisScale {

    /** 一个显示单位档：当基准单位下的步长不小于 minStep 时启用。 */
    public static final class Unit {
        public final double minStep;  // 基准单位下的步长阈值
        public final double factor;   // 基准单位 → 显示单位
        public final String name;

        public Unit(double minStep, double factor, String name) {
            this.minStep = minStep;
            this.factor = factor;
            this.name = name;
        }
    }

    /** 一次跨度换算的结果。 */
    public static final class Scale {
        public final double factor;
        public final String unit;
        public final int decimals;
        public final double stepBase;   // 基准单位下的步长
        public final double tickStep;   // 显示单位下的刻度步长
        public final String labelPrefix;

        Scale(double stepBase, double factor, String unit, int decimals, String labelPrefix) {
            this.stepBase = stepBase;
            this.factor = factor;
            this.unit = unit;
            this.decimals = decimals;
            this.tickStep = stepBase * factor;
            this.labelPrefix = labelPrefix;
        }

        /** 基准单位 → 显示单位。 */
        public double scale(double v) {
            return v * factor;
        }

        /** 轴标题，遵循「单位写在标题里」的约定（如 Time / min）。 */
        public String axisLabel() {
            return labelPrefix + " / " + unit;
        }
    }

    /** 长时程经过时间：时间友好的 1/2/5/10/15/30 秒及其 60 倍进阶。 */
    private static final double[] ELAPSED_STEPS = {
        1, 2, 5, 10, 15, 30,
        60, 120, 300, 600, 900, 1800,
        3600, 7200, 10800, 21600, 43200,
        86400, 172800, 432000
    };

    public static final AxisScale ELAPSED = new AxisScale("Time", ELAPSED_STEPS, 3, 8,
        new Unit[]{
            new Unit(1, 1.0, "s"),
            new Unit(60, 1.0 / 60, "min"),
            new Unit(3600, 1.0 / 3600, "h"),
            new Unit(86400, 1.0 / 86400, "d")
        });

    /** 超短脉冲时间：基准单位秒，步长 1/2/5 × 10^n 秒（10⁻¹⁵ 至 10⁻⁸）。 */
    public static final AxisScale PULSE = new AxisScale("Time", decimalSteps(-15, -8), 3, 8,
        new Unit[]{
            new Unit(1e-15, 1e15, "fs"),
            new Unit(1e-12, 1e12, "ps"),
            new Unit(1e-9, 1e9, "ns")
        });

    private final String labelPrefix;
    private final double[] steps;
    private final int minTicks;
    private final int maxTicks;
    private final Unit[] units;

    public AxisScale(String labelPrefix, double[] steps, int minTicks, int maxTicks, Unit[] units) {
        if (steps == null || steps.length == 0 || units == null || units.length == 0) {
            throw new IllegalArgumentException("steps 与 units 均不能为空");
        }
        this.labelPrefix = labelPrefix == null ? "" : labelPrefix;
        this.steps = steps.clone();
        this.minTicks = minTicks;
        this.maxTicks = maxTicks;
        this.units = units.clone();
    }

    /** 依据基准单位下的数据跨度选择单位与刻度参数；跨度非法或为 0 时回落为最小档。 */
    public Scale forSpan(double spanBase) {
        double step = (!Double.isFinite(spanBase) || spanBase <= 0)
                ? steps[0] : chooseStep(spanBase);
        Unit chosen = units[0];
        for (Unit u : units) {
            if (step >= u.minStep - Math.abs(u.minStep) * 1e-12) {
                chosen = u;
            }
        }
        return new Scale(step, chosen.factor, chosen.name, decimalsFor(step * chosen.factor), labelPrefix);
    }

    /** 选出使刻度数落在 [minTicks, maxTicks] 的最大步长；无命中时取最接近目标刻度数者。 */
    double chooseStep(double spanBase) {
        double largestInRange = -1;
        double fallback = steps[0];
        double target = (minTicks + maxTicks) / 2.0;
        double bestDist = Double.POSITIVE_INFINITY;
        for (double s : steps) {
            double n = spanBase / s;
            if (n >= minTicks && n <= maxTicks && s > largestInRange) {
                largestInRange = s;
            }
            double dist = Math.abs(n - target);
            if (dist < bestDist) {
                bestDist = dist;
                fallback = s;
            }
        }
        return largestInRange > 0 ? largestInRange : fallback;
    }

    /** 求刻度步长在显示单位下的最少小数位（0–2），使刻度数字为有限小数。 */
    static int decimalsFor(double scaledStep) {
        for (int d = 0; d <= 2; d++) {
            double scaled = scaledStep * Math.pow(10, d);
            if (Math.abs(scaled - Math.rint(scaled)) < 1e-9) {
                return d;
            }
        }
        return 2;
    }

    private static double[] decimalSteps(int minExp, int maxExp) {
        java.util.List<Double> out = new java.util.ArrayList<>();
        for (int e = minExp; e <= maxExp; e++) {
            double mag = Math.pow(10, e);
            for (int m : new int[]{1, 2, 5}) {
                out.add(m * mag);
            }
        }
        double[] arr = new double[out.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = out.get(i);
        }
        return arr;
    }
}
