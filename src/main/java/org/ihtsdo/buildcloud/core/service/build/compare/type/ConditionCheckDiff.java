package org.ihtsdo.buildcloud.core.service.build.compare.type;

import org.ihtsdo.buildcloud.core.service.build.compare.BuildComparisonManager;
import org.ihtsdo.buildcloud.core.service.build.compare.DefaultComponentComparisonReport;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

final class ConditionCheckDiff {

    private ConditionCheckDiff() {
    }

    static <T> void addDifferences(List<DefaultComponentComparisonReport> reports, List<T> leftReport, List<T> rightReport,
                                   Function<T, String> checkName, Function<T, ?> result, Function<T, String> message) {
        List<String> leftCheckNames = leftReport.stream().map(checkName).toList();
        List<String> rightCheckNames = rightReport.stream().map(checkName).toList();
        leftReport.stream().filter(item -> !rightCheckNames.contains(checkName.apply(item))).forEach(item ->
                reports.add(row(checkName.apply(item), BuildComparisonManager.ComparisonState.DELETED.name(), item, null)));
        rightReport.stream().filter(item -> !leftCheckNames.contains(checkName.apply(item))).forEach(item ->
                reports.add(row(checkName.apply(item), BuildComparisonManager.ComparisonState.ADD_NEW.name(), null, item)));
        for (T leftItem : leftReport) {
            for (T rightItem : rightReport) {
                if (checkName.apply(leftItem).equals(checkName.apply(rightItem))
                        && (!Objects.equals(result.apply(leftItem), result.apply(rightItem))
                        || !Objects.equals(message.apply(leftItem), message.apply(rightItem)))) {
                    reports.add(row(checkName.apply(rightItem), BuildComparisonManager.ComparisonState.RESULT_MISMATCH.name(),
                            result.apply(leftItem), result.apply(rightItem)));
                }
            }
        }
    }

    private static DefaultComponentComparisonReport row(String name, String status, Object expected, Object actual) {
        DefaultComponentComparisonReport dto = new DefaultComponentComparisonReport();
        dto.setName(name);
        dto.setStatus(status);
        dto.setExpected(expected);
        dto.setActual(actual);
        return dto;
    }
}
