package org.ihtsdo.buildcloud.core.dao;

import io.awspring.cloud.s3.ObjectMetadata;
import org.ihtsdo.buildcloud.core.dao.helper.S3PathHelper;
import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.buildcloud.core.service.build.compare.BuildComparisonReport;
import org.ihtsdo.buildcloud.core.service.build.compare.FileDiffReport;
import org.ihtsdo.otf.dao.s3.S3Client;
import org.ihtsdo.otf.dao.s3.helper.FileHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.FileCopyUtils;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.core.JsonEncoding;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class RegressionTestReportDAOImpl implements RegressionTestReportDAO {

	private static final Logger LOGGER = LoggerFactory.getLogger(RegressionTestReportDAOImpl.class);

	private final FileHelper srsFileHelper;

	private final ObjectMapper objectMapper;

	private final S3Client s3Client;

	private final S3PathHelper pathHelper;

	private final String buildBucketName;

	@Autowired
	public RegressionTestReportDAOImpl(@Value("${srs.storage.bucketName}") final String storageBucketName,
			final S3Client s3Client,
			final ObjectMapper objectMapper,
			final S3PathHelper pathHelper) {
		this.buildBucketName = storageBucketName;
		this.srsFileHelper = new FileHelper(storageBucketName, s3Client);
		this.s3Client = s3Client;
		this.objectMapper = objectMapper;
		this.pathHelper = pathHelper;
	}

	@Override
	public void saveBuildComparisonReport(String releaseCenterKey, String productKey, String compareId, BuildComparisonReport report) throws IOException {
		File reportFile = toJson(report);
		try (FileInputStream reportInputStream = new FileInputStream(reportFile)) {
			s3Client.putObject(buildBucketName, pathHelper.getBuildComparisonReportPath(releaseCenterKey, productKey, compareId), reportInputStream, ObjectMetadata.builder().build(), reportFile.length());
		} finally {
			if (reportFile != null) {
				Files.deleteIfExists(reportFile.toPath());
			}
		}
	}

	@Override
	public List<String> listBuildComparisonReportPaths(String releaseCenterKey, String productKey) {
		final String reportPath = pathHelper.getBuildComparisonReportPath(releaseCenterKey, productKey, null);
		final String legacyReportPath = pathHelper.getLegacyBuildComparisonReportPath(releaseCenterKey, productKey, null);
		Set<String> allPaths = new LinkedHashSet<>();
		addReportFileNames(allPaths, srsFileHelper.listFiles(reportPath));
		addReportFileNames(allPaths, srsFileHelper.listFiles(legacyReportPath));
		return new ArrayList<>(allPaths);
	}

	@Override
	public BuildComparisonReport getBuildComparisonReport(String releaseCenterKey, String productKey, String compareId) throws IOException {
		if (!StringUtils.hasText(compareId)) {
			return null;
		}
		String filePath = pathHelper.getBuildComparisonReportPath(releaseCenterKey, productKey, compareId);
		BuildComparisonReport report = getBuildComparisonReportAtPath(filePath);
		if (report != null) {
			return report;
		}
		String legacyFilePath = pathHelper.getLegacyBuildComparisonReportPath(releaseCenterKey, productKey, compareId);
		return getBuildComparisonReportAtPath(legacyFilePath);
	}

	@Override
	public void deleteBuildComparisonReport(String releaseCenterKey, String productKey, String compareId) {
		String filePath = pathHelper.getBuildComparisonReportPath(releaseCenterKey, productKey, compareId);
		s3Client.deleteObject(buildBucketName, filePath);
		String legacyFilePath = pathHelper.getLegacyBuildComparisonReportPath(releaseCenterKey, productKey, compareId);
		s3Client.deleteObject(buildBucketName, legacyFilePath);
	}

	@Override
	public void saveFileComparisonReport(String releaseCenterKey, String productKey, String compareId, boolean ignoreIdComparison, FileDiffReport report) throws IOException {
		File reportFile = toJson(report);
		try (FileInputStream reportInputStream = new FileInputStream(reportFile)) {
			String reportFileName = report.getFileName().replace(".txt", ".diff.json") + "-" + ignoreIdComparison;
			s3Client.putObject(buildBucketName, pathHelper.getFileComparisonReportPath(releaseCenterKey, productKey, compareId, reportFileName), reportInputStream, ObjectMetadata.builder().build(), reportFile.length());
		} finally {
			if (reportFile != null) {
				Files.deleteIfExists(reportFile.toPath());
			}
		}
	}

	@Override
	public FileDiffReport getFileComparisonReport(String releaseCenterKey, String productKey, String compareId, String fileName, boolean ignoreIdComparison) throws IOException {
		String reportFileName = fileName.replace(".txt", ".diff.json") + "-" + ignoreIdComparison;
		String filePath = pathHelper.getFileComparisonReportPath(releaseCenterKey, productKey, compareId, reportFileName);
		FileDiffReport report = getFileDiffReportAtPath(filePath);
		if (report != null) {
			return report;
		}
		String legacyFilePath = pathHelper.getLegacyFileComparisonReportPath(releaseCenterKey, productKey, compareId, reportFileName);
		return getFileDiffReportAtPath(legacyFilePath);
	}

	private BuildComparisonReport getBuildComparisonReportAtPath(String filePath) throws IOException {
		try (final InputStream s3Object = s3Client.getObject(buildBucketName, filePath)) {
			if (s3Object != null) {
				final String reportJson = FileCopyUtils.copyToString(new InputStreamReader(s3Object, RF2Constants.UTF_8));
				if (!StringUtils.hasText(reportJson)) {
					LOGGER.warn("Skipping empty build comparison report at {}", filePath);
					return null;
				}
				try (JsonParser jsonParser = objectMapper.createParser(reportJson)) {
					return jsonParser.readValueAs(BuildComparisonReport.class);
				}
			}
		} catch (S3Exception e) {
			if (e.statusCode() == 404) {
				return null;
			}
			throw e;
		}
		return null;
	}

	private FileDiffReport getFileDiffReportAtPath(String filePath) throws IOException {
		try (final InputStream s3Object = s3Client.getObject(buildBucketName, filePath)) {
			if (s3Object != null) {
				final String reportJson = FileCopyUtils.copyToString(new InputStreamReader(s3Object, RF2Constants.UTF_8));
				if (!StringUtils.hasText(reportJson)) {
					LOGGER.warn("Skipping empty file comparison report at {}", filePath);
					return null;
				}
				try (JsonParser jsonParser = objectMapper.createParser(reportJson)) {
					return jsonParser.readValueAs(FileDiffReport.class);
				}
			}
		} catch (S3Exception e) {
			if (e.statusCode() == 404) {
				return null;
			}
			throw e;
		}
		return null;
	}

	/**
	 * Skip S3 folder placeholders. Their relative name is blank, and reading that 0-byte key
	 * throws "Unexpected end-of-input" for {@code BuildComparisonReport}. Report keys may contain
	 * '/' (for example a leading slash or an extra folder), so those names are kept.
	 */
	private static void addReportFileNames(Set<String> allPaths, List<String> paths) {
		for (String path : paths) {
			if (StringUtils.hasText(path) && path.endsWith(".json") && path.length() > ".json".length()) {
				allPaths.add(path);
			}
		}
	}

	private File toJson(final Object obj) throws IOException {
		final File temp = File.createTempFile("tempJson", ".tmp");
		final ObjectMapper nonIndentingMapper = objectMapper.rebuild().disable(SerializationFeature.INDENT_OUTPUT).build();
		try (JsonGenerator jsonGenerator = nonIndentingMapper.createGenerator(temp, JsonEncoding.UTF8)) {
			jsonGenerator.writePOJO(obj);
		}
		return temp;
	}
}
