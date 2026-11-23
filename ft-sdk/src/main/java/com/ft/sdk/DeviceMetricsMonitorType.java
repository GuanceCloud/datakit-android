package com.ft.sdk;

import com.ft.sdk.garble.utils.Constants;

import java.util.HashMap;

/**
 * Device detection type
 * <p>
 * In View transmission type {@link FTRUMGlobalManager#startView(String, HashMap)}
 * Output the battery, memory, CPU, FPS, etc. of the page, through these information to judge the experience of the user browsing the current page,
 * Through observation of the cloud Studio <a href="https://docs.guance.com/real-user-monitoring/explorer/view/">View</a> for inspection
 * <p>
 * Select metrics with {@link FTRUMConfig#setDeviceMetricsMonitorTypes(DeviceMetricsMonitorType...)}.
 * See {@link DetectFrequency } for collection frequency
 *
 * Pass one or more enum values directly. Use {@link #ALL} for all metrics or no arguments
 * to disable monitoring. The integer overloads also accept values combined with bitwise OR
 * ({@code |}) and {@link #NO_SET} to disable monitoring.
 * <pre>{@code
 * config.setDeviceMetricsMonitorTypes(
 *         DeviceMetricsMonitorType.CPU,
 *         DeviceMetricsMonitorType.MEMORY);
 * }</pre>
 *
 * @author Brandon
 */

public enum DeviceMetricsMonitorType {


    /**
     * All View metrics: {@link #BATTERY}, {@link #MEMORY}, {@link #CPU} and {@link #FPS}.
     */
    ALL(0xFFFFFFFF),
    /**
     * Battery current (on supported devices), reported as {@link Constants#KEY_BATTERY_CURRENT_AVG} and {@link Constants#KEY_BATTERY_CURRENT_MAX}.
     */
    BATTERY(1 << 1),
    /**
     * Memory usage, reported as {@link Constants#KEY_MEMORY_AVG} and {@link Constants#KEY_MEMORY_MAX}.
     */
    MEMORY(1 << 2),
    /**
     * Device CPU usage
     * <p>
     * {@link Constants#KEY_CPU_TICK_COUNT_PER_SECOND }
     */
    CPU(1 << 3),
    /**
     * Frame rate, reported as {@link Constants#KEY_FPS_AVG} and {@link Constants#KEY_FPS_MINI}.
     */
    FPS(1 << 4);
    private final int value;
    /**
     * Not set, used for monitoring un-set judgment {@link  FTMonitorManager},
     */
    public static final int NO_SET = 0;


    /**
     * Internal use constructor
     *
     * @param value Integer
     */
    DeviceMetricsMonitorType(int value) {

        this.value = value;
    }

    /**
     * @return Get {@link DeviceMetricsMonitorType} integer value
     */
    public int getValue() {
        return value;
    }
}
