package org.ihtsdo.buildcloud.core.service.build.compare.type;

import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.dao.helper.S3PathHelper;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.entity.PreConditionCheckReport;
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
public class PreConditionCheckComparison extends ComponentComparison {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreConditionCheckComparison.class);

    private final BuildDAO buildDAO;

    private final PublishService publishService;

    @Autowired
    public PreConditionCheckComparison(BuildDAO buildDAO, PublishService publishService) {
        this.buildDAO = buildDAO;
        this.publishService = publishService;
    }

    @Override
    public String getTestName() {
        return BuildComparisonManager.TestType.PRE_CONDITION_TEST.getLabel();
    }

    @Override
    public String getTestNameShortname() {
        return BuildComparisonManager.TestType.PRE_CONDITION_TEST.name();
    }

    @Override
    public int getTestOrder() {
        return BuildComparisonManager.TestType.PRE_CONDITION_TEST.getTestOrder();
    }

    @Override
    public void findDiff(Build leftBuild, Build rightBuild) {
        List<DefaultComponentComparisonReport> reports = new ArrayList<>();
        MissingComparisonReport.Sides<PreConditionCheckReport> loaded = MissingComparisonReport.loadBoth(
                "pre-condition results", "Pre-condition report not found: ", leftBuild, rightBuild, this::getPreConditionCheckReport, LOGGER);
        if (loaded.failure() != null) {
            fail(loaded.failure());
            return;
        }
        ConditionCheckDiff.addDifferences(reports, loaded.left(), loaded.right(),
                PreConditionCheckReport::getPreConditionCheckName, PreConditionCheckReport::getResult, PreConditionCheckReport::getMessage);
        if (!reports.isEmpty()) {
            fail(reports);
        } else {
            pass();
        }
    }

    @Override
    public ComponentComparison newInstance(BuildDAO buildDAO, PublishService publishService, String releaseValidationFrameworkUrl, String authenticationToken) {
        return new PreConditionCheckComparison(buildDAO, publishService);
    }

    private List<PreConditionCheckReport> getPreConditionCheckReport(Build build) throws IOException {
        Build found = buildDAO.find(build.getReleaseCenterKey(), build.getProductKey(), build.getId(), false, false, false, null);
        if (found != null) {
            return buildDAO.getPreConditionCheckReport(build);
        }
        PublishedBuildLocation published = PublishedBuildLocation.find(publishService, build);
        if (published == null) {
            return new ArrayList<>();
        }
        return buildDAO.getPreConditionCheckReport(published.bucketName, published.buildPath + S3PathHelper.PRE_CONDITION_CHECKS_REPORT);
    }
}
