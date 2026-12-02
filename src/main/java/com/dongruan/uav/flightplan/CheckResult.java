package com.dongruan.uav.flightplan;

import java.util.List;

/**
 * 提交前的自动校验结果。有 violation 就不许提交，warning 只提示。
 */
public record CheckResult(boolean passed, List<String> violations, List<String> warnings) {
}
