package org.ihtsdo.buildcloud.core.service.build.compare.type;

import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.dao.helper.S3PathHelper;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.entity.PostConditionCheckReport;
import org.ihtsdo.buildcloud.core.service.PublishService;
import org.ihtsdo.buildcloud.core.service.build.compare.BuildComparisonManager;
import org.ihtsdo.buildcloud.core.service.build.compare.ComponentComparison;
import org.ihtsdo.buildcloud.core.service.build.compare.DefaultComponentComparisonReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Service
public class PostConditionCheckComparison extends ComponentComparison {

    private static final Logger LOGGER = LoggerFactory.getLogger(PostConditionCheckComparison.class);

    private final BuildDAO buildDAO;

    private final PublishService publishService;

    @Override
    public String getTestName() {
        return BuildComparisonManager.TestType.POST_CONDITION_TEST.getLabel();
    }

    @Override
    public String getTestNameShortname() {
        return BuildComparisonManager.TestType.POST_CONDITION_TEST.name();
    }

    @Override
    public int getTestOrder() {
        return BuildComparisonManager.TestType.POST_CONDITION_TEST.getTestOrder();
    }

    @Autowired
    public PostConditionCheckComparison(BuildDAO buildDAO, PublishService publishService) {
        this.buildDAO = buildDAO;
        this.publishService = publishService;
    }

    @Override
    public void findDiff(Build leftBuild, Build rightBuild) {
        List<DefaultComponentComparisonReport> reports = new ArrayList<>();
        MissingComparisonReport.Sides<PostConditionCheckReport> loaded = MissingComparisonReport.loadBoth(
                "post-condition results", "Post-condition report not found: ", leftBuild, rightBuild, this::getPostConditionCheckReport, LOGGER);
        if (loaded.failure() != null) {
            fail(loaded.failure());
            return;
        }
        ConditionCheckDiff.addDifferences(reports, loaded.left(), loaded.right(),
                PostConditionCheckReport::getPostConditionCheckName, PostConditionCheckReport::getResult, PostConditionCheckReport::getMessage);
        if (!reports.isEmpty()) {
            fail(reports);
        } else {
            pass();
        }
    }

    @Override
    public ComponentComparison newInstance(BuildDAO buildDAO, PublishService publishService, String releaseValidationFrameworkUrl, String authenticationToken) {
        return  new PostConditionCheckComparison(buildDAO, publishService);
    }

    private List<PostConditionCheckReport> getPostConditionCheckReport(Build build) throws IOException {
        Build found = buildDAO.find(build.getReleaseCenterKey(), build.getProductKey(), build.getId(), false, false, false, null);
        if (found != null) {
            return buildDAO.getPostConditionCheckReport(build);
        }
        PublishedBuildLocation published = PublishedBuildLocation.find(publishService, build);
        if (published == null) {
            return new ArrayList<>();
        }
        return buildDAO.getPostConditionCheckReport(published.bucketName, published.buildPath + S3PathHelper.POST_CONDITION_CHECKS_REPORT);
    }
}
