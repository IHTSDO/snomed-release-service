package org.ihtsdo.buildcloud.core.service.build.compare.type;

import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.service.PublishService;
import org.ihtsdo.buildcloud.core.service.build.compare.BuildComparisonManager;
import org.ihtsdo.buildcloud.core.service.build.compare.ComponentComparison;
import org.ihtsdo.buildcloud.core.service.build.compare.DefaultComponentComparisonReport;
import org.ihtsdo.buildcloud.core.service.build.compare.ValidationComparisonReport;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class RVFReportComparison extends ComponentComparison {

    /**
     * RVF puts {@code status} first on a real result. A missing result is a small JSON object with
     * {@code Message} and no status, and the compare job stays {@code RUNNING} until that poll times out.
     */
    private static final Pattern RVF_REPORT_STATUS = Pattern.compile(
            "\"status\"\\s*:\\s*\"(QUEUED|READY|RUNNING|FAILED|COMPLETE)\"", Pattern.CASE_INSENSITIVE);

    private static final int REPORT_PROBE_BYTES = 4096;

    private String releaseValidationFrameworkUrl;

    private String authenticationToken;

    public RVFReportComparison(@Value("${rvf.url}") String releaseValidationFrameworkUrl, @Value("${authentication.token:#{null}}") String authenticationToken) {
        this.releaseValidationFrameworkUrl = releaseValidationFrameworkUrl;
        this.authenticationToken = authenticationToken;
    }

    public enum RVFTestName {
        REPORT_URL("RVF report URL"), STATUS("RVF status"), TOTAL_FAILURES("RVF total failures"), TOTAL_WARNINGS("RVF total warnings");

        private final String label;

        RVFTestName(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    @Override
    public String getTestName() {
        return BuildComparisonManager.TestType.RVF_REPORT_TEST.getLabel();
    }

    @Override
    public String getTestNameShortname() {
        return BuildComparisonManager.TestType.RVF_REPORT_TEST.name();
    }

    @Override
    public int getTestOrder() {
        return BuildComparisonManager.TestType.RVF_REPORT_TEST.getTestOrder();
    }

    @Override
    public void findDiff(Build leftBuild, Build rightBuild) throws IOException {
        List<DefaultComponentComparisonReport> reports = new ArrayList<>();
        if (StringUtils.hasLength(leftBuild.getRvfURL()) && StringUtils.hasLength(rightBuild.getRvfURL())) {
            try {
                String validationComparisonReportString = getValidationComparisonReport(leftBuild.getRvfURL(), rightBuild.getRvfURL());
                ObjectMapper objectMapper = JsonMapper.builder().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false).build();
                final ValidationComparisonReport highLevelValidationReport = objectMapper.readValue(validationComparisonReportString, ValidationComparisonReport.class);
                if (ValidationComparisonReport.Status.PASS.equals(highLevelValidationReport.getStatus())) {
                    pass(validationComparisonReportString);
                } else {
                    fail(validationComparisonReportString);
                }
            } catch (RvfReportNotFoundException e) {
                failReportNotFound(leftBuild, rightBuild, reports);
            } catch (BusinessServiceException | InterruptedException e) {
                fail("Failed to compare RVF results. Error: " + e.getMessage());
            }
        } else if (StringUtils.hasLength(leftBuild.getRvfURL()) || StringUtils.hasLength(rightBuild.getRvfURL())) {
            failReportNotFound(leftBuild, rightBuild, reports);
        }
    }

    private void failReportNotFound(Build leftBuild, Build rightBuild, List<DefaultComponentComparisonReport> reports) {
        DefaultComponentComparisonReport dto = new DefaultComponentComparisonReport();
        dto.setName(RVFTestName.REPORT_URL.getLabel());
        dto.setStatus(BuildComparisonManager.ComparisonState.NOT_FOUND.name());
        dto.setExpected(StringUtils.hasLength(leftBuild.getRvfURL()) ? leftBuild.getRvfURL() : null);
        dto.setActual(StringUtils.hasLength(rightBuild.getRvfURL()) ? rightBuild.getRvfURL() : null);
        reports.add(dto);
        fail(reports);
    }

    private static final class RvfReportNotFoundException extends Exception {
        private RvfReportNotFoundException() {
        }
    }

    @Override
    public ComponentComparison newInstance(BuildDAO buildDAO, PublishService publishService, String releaseValidationFrameworkUrl, String authenticationToken) {
        return new RVFReportComparison(releaseValidationFrameworkUrl, authenticationToken);
    }

    private String getValidationComparisonReport(String leftUrl, String rightUrl) throws InterruptedException, BusinessServiceException, RvfReportNotFoundException {
        RestTemplate rvfRestTemplate = new RestTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.add("Cookie", this.authenticationToken);
        assertReportsFound(rvfRestTemplate, headers, leftUrl, rightUrl);
        URI uri = rvfRestTemplate.postForLocation(releaseValidationFrameworkUrl + "compare?prospectiveReportUrl=" + rightUrl + "&previousReportUrl=" + leftUrl, new HttpEntity<>(null, headers));
        if (uri == null) {
            throw new BusinessServiceException("Location must not be null.");
        }

        final int pollPeriod = 60 * 1000; // 1 minute
        final int maxPollPeriod = 3600000;

        int count = 0;
        while (true) {
            Thread.sleep(pollPeriod);
            count += pollPeriod;

            ResponseEntity<String> response = rvfRestTemplate.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class);
            String validationReportString = response.getBody();
            if (StringUtils.hasLength(validationReportString)) {
                ObjectMapper objectMapper = JsonMapper.builder().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false).build();
                final ValidationComparisonReport highLevelValidationReport = objectMapper.readValue(validationReportString, ValidationComparisonReport.class);
                if (!ValidationComparisonReport.Status.RUNNING.equals(highLevelValidationReport.getStatus())) {
                    return validationReportString;
                }
            }

            if (count > maxPollPeriod) {
                throw new BusinessServiceException(String.format("RVF reports %s did not complete comparing within the allotted time (%s minutes).", uri.toString(), maxPollPeriod / (60 * 1000)));
            }
        }
    }

    private void assertReportsFound(RestTemplate rvfRestTemplate, HttpHeaders headers, String leftUrl, String rightUrl) throws BusinessServiceException, RvfReportNotFoundException {
        if (isReportMissing(rvfRestTemplate, headers, leftUrl) || isReportMissing(rvfRestTemplate, headers, rightUrl)) {
            throw new RvfReportNotFoundException();
        }
    }

    private boolean isReportMissing(RestTemplate rvfRestTemplate, HttpHeaders headers, String reportUrl) throws BusinessServiceException {
        try {
            Boolean missing = rvfRestTemplate.execute(reportUrl, HttpMethod.GET, request -> request.getHeaders().addAll(headers), this::reportPrefixIsMissing);
            return Boolean.TRUE.equals(missing);
        } catch (HttpStatusCodeException e) {
            if (e.getStatusCode().value() == 404) {
                return true;
            }
            throw new BusinessServiceException(String.format("Failed to retrieve RVF report %s. HTTP %s.", reportUrl, e.getStatusCode().value()));
        }
    }

    private boolean reportPrefixIsMissing(ClientHttpResponse response) throws IOException {
        InputStream body = response.getBody();
        if (body == null) {
            return false;
        }
        byte[] prefix = body.readNBytes(REPORT_PROBE_BYTES);
        return isMissingRvfReport(new String(prefix, StandardCharsets.UTF_8));
    }

    /**
     * @param body the start of an RVF result response. A present report includes a textual {@code status}.
     *             A missing one is {@code {"Message":"No validation state found at ..."}} with no status.
     */
    static boolean isMissingRvfReport(String body) {
        if (!StringUtils.hasLength(body) || RVF_REPORT_STATUS.matcher(body).find()) {
            return false;
        }
        String normalized = body.toLowerCase(Locale.ROOT);
        if (normalized.contains("no validation state found")) {
            return true;
        }
        return normalized.contains("\"error\"") && normalized.contains("not found");
    }
}
