package org.ihtsdo.buildcloud.core.service.build.compare.type;

import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.otf.rest.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.springframework.util.CollectionUtils;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A missing comparison input should fail that check immediately. Callers used to drop the error
 * and leave the check as not run, which the overall comparison then treated as a pass.
 */
final class MissingComparisonReport {

    private MissingComparisonReport() {
    }

    static boolean isNotFound(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof FileNotFoundException || current instanceof ResourceNotFoundException) {
                return true;
            }
            String typeName = current.getClass().getSimpleName();
            if (typeName.contains("NoSuchKey") || typeName.contains("NotFound")) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("not found")) {
                return true;
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                break;
            }
            current = cause;
        }
        return false;
    }

    static String missingBuildIds(String leftBuildId, boolean leftMissing, String rightBuildId, boolean rightMissing) {
        List<String> missing = new ArrayList<>();
        if (leftMissing) {
            missing.add(leftBuildId);
        }
        if (rightMissing) {
            missing.add(rightBuildId);
        }
        return String.join(", ", missing);
    }

    static String failure(String comparison, String detail) {
        return "Failed to compare " + comparison + ". Error: " + detail;
    }

    static <T> Sides<T> loadBoth(String comparison, String notFoundLabel, Build leftBuild, Build rightBuild,
                                 ReportSource<T> source, Logger logger) {
        Loaded<T> left = read(source, leftBuild, comparison, logger);
        Loaded<T> right = read(source, rightBuild, comparison, logger);
        String loadError = combineLoadErrors(left.error, right.error);
        if (loadError != null) {
            return new Sides<>(left.report, right.report, failure(comparison, loadError));
        }
        if (CollectionUtils.isEmpty(left.report) || CollectionUtils.isEmpty(right.report)) {
            String missing = missingBuildIds(leftBuild.getId(), CollectionUtils.isEmpty(left.report),
                    rightBuild.getId(), CollectionUtils.isEmpty(right.report));
            return new Sides<>(left.report, right.report, failure(comparison, notFoundLabel + missing));
        }
        return new Sides<>(left.report, right.report, null);
    }

    private static <T> Loaded<T> read(ReportSource<T> source, Build build, String comparison, Logger logger) {
        try {
            return new Loaded<>(source.load(build), null);
        } catch (IOException | ResourceNotFoundException | S3Exception e) {
            logger.error("Failed to load {} for build {}", comparison, build.getId(), e);
            return new Loaded<>(null, isNotFound(e) ? null : e.getMessage());
        }
    }

    private static String combineLoadErrors(String leftError, String rightError) {
        if (leftError == null) {
            return rightError;
        }
        if (rightError == null) {
            return leftError;
        }
        return leftError + "; " + rightError;
    }

    @FunctionalInterface
    interface ReportSource<T> {
        List<T> load(Build build) throws IOException;
    }

    record Sides<T>(List<T> left, List<T> right, String failure) {
    }

    private record Loaded<T>(List<T> report, String error) {
    }
}
