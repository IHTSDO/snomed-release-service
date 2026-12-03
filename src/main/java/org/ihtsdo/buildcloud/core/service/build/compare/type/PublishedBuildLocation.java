package org.ihtsdo.buildcloud.core.service.build.compare.type;

import org.ihtsdo.buildcloud.core.dao.helper.S3PathHelper;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.service.PublishService;

import java.util.Map;

final class PublishedBuildLocation {

    final String bucketName;
    final String buildPath;

    private PublishedBuildLocation(String bucketName, String buildPath) {
        this.bucketName = bucketName;
        this.buildPath = buildPath;
    }

    static PublishedBuildLocation find(PublishService publishService, Build build) {
        Map<String, String> publishedBuildPathMap = publishService.getPublishedBuildPathMap(build.getReleaseCenterKey(), build.getProductKey());
        if (!publishedBuildPathMap.containsKey(build.getId())) {
            return null;
        }
        String absoluteBuildPath = publishedBuildPathMap.get(build.getId());
        int separator = absoluteBuildPath.indexOf(S3PathHelper.SEPARATOR);
        return new PublishedBuildLocation(
                absoluteBuildPath.substring(0, separator),
                absoluteBuildPath.substring(separator + 1));
    }
}
