package org.ihtsdo.buildcloud.core.dao;

import org.ihtsdo.buildcloud.core.dao.io.AsyncPipedStreamBean;
import org.ihtsdo.buildcloud.core.entity.*;
import org.ihtsdo.buildcloud.core.service.BuildService;
import org.ihtsdo.buildcloud.rest.pojo.BuildPage;
import org.ihtsdo.otf.rest.exception.BadConfigurationException;
import org.springframework.data.domain.PageRequest;

import java.io.*;
import java.util.List;
import java.util.Collection;
import java.util.Optional;
import java.util.function.Function;

public interface BuildDAO {

	void copyManifestFileFromProduct(Build build);

	void save(Build build) throws IOException;

	void updateQATestConfig(Build build) throws IOException;

	void updateBuildConfiguration(Build build) throws IOException;

	List<Build> findAllDesc(String releaseCenterKey, String productKey, Boolean includeBuildConfiguration, Boolean includeQAConfiguration, Boolean includeRvfURL, Boolean visibility);

	BuildPage<Build> findAll(String releaseCenterKey, String productKey, Boolean includeBuildConfiguration, Boolean includeQAConfiguration, Boolean includeRvfURL, Boolean visibility, BuildService.View viewMode, List<Integer> forYears, PageRequest pageRequest);

	Build find(String releaseCenterKey, String productKey, String buildId, Boolean includeBuildConfiguration, Boolean includeQAConfiguration, Boolean includeRvfURL, Boolean visibility);

	void delete(String releaseCenterKey, String productKey, String buildId);

	void loadConfiguration(Build build) throws IOException;

	void loadBuildConfiguration(Build build) throws IOException;

	void updateStatus(Build build, Build.Status newStatus) throws IOException;

	void addTag(Build build, Build.Tag tag) throws IOException;

	void saveTags(Build build, List<Build.Tag> tags) throws IOException;

	void assertStatus(Build build, Build.Status ensureStatus) throws BadConfigurationException;

	InputStream getOutputFileStream(Build build, String filePath);

	List<String> listInputFileNames(Build build);

	InputStream getInputFileStream(Build build, String relativeFilePath);

	InputStream getLocalInputFileStream(Build build, String relativeFilePath) throws FileNotFoundException;

	AsyncPipedStreamBean getOutputFileOutputStream(Build build, String relativeFilePath) throws IOException;

	AsyncPipedStreamBean getLogFileOutputStream(Build build, String relativeFilePath) throws IOException;

	void copyInputFileToOutputFile(Build build, String relativeFilePath);

	void copyBuildToAnother(String sourceBucketName, String sourceBuildPath, String destinationBucketName, String destBuildPath, String folder);

	InputStream getOutputFileInputStream(Build build, String name);

	InputStream getOutputFileInputStream(String buildPath, String name);

	InputStream getOutputFileInputStream(String bucketName, String buildPath, String name) throws IOException;

	String putOutputFile(Build build, File file, boolean calcMD5) throws IOException;

	String putOutputFile(Build build, File file) throws IOException;

	String putInputFile(Build build, File file, final boolean calcMD5) throws IOException;

	InputStream getManifestStream(Build build);

	List<String> listTransformedFilePaths(Build build);

	List<String> listOutputFilePaths(Build build);

	List<String> listOutputFilePaths(String buildPath);

	List<String> listOutputFilePaths(String bucketName, String buildPath);

	List<String> listBuildLogFilePaths(Build build);

	InputStream getLogFileStream(Build build, String logFileName);

	String getTelemetryBuildLogFilePath(Build build);

	AsyncPipedStreamBean getTransformedFileOutputStream(Build build, String relativeFilePath) throws IOException;

	OutputStream getLocalTransformedFileOutputStream(Build build, String relativeFilePath) throws FileNotFoundException;

	InputStream getTransformedFileAsInputStream(Build build, String relativeFilePath);

	InputStream getPublishedFileArchiveEntry(String releaseCenterKey, String targetFileName, String previousPublishedPackage) throws IOException;

	/**
	 * @param fileSelector given the names, without any folder path, of the files in the published package, picks the
	 *                     one to return; its {@code toString} describes what it looks for, for logging
	 * @return the selected file, or null if none is selected
	 */
	InputStream getPublishedFileArchiveEntry(String releaseCenterKey, Function<Collection<String>, Optional<String>> fileSelector, String publishedPackage) throws IOException;

	/**
	 * @param fileSelector given the names, without any folder path, of the files in the published package, picks the
	 *                     ones to return; its {@code toString} describes what it looks for, for logging
	 * @return the selected files, in the order picked, or an empty list if none is selected
	 */
	List<InputStream> getPublishedFileArchiveEntries(String releaseCenterKey, Function<Collection<String>, List<String>> fileSelector, String publishedPackage) throws IOException;

	void persistReport(Build build);

	void renameTransformedFile(Build build, String sourceFileName, String targetFileName, boolean deleteOriginal);

	void loadQaTestConfig(Build build) throws IOException;

	String getOutputFilePath(Build build, String filename);

	String getManifestFilePath(Build build);

	InputStream getBuildReportFileStream(Build build);

	InputStream getBuildInputFilesPrepareReportStream(Build build);

	boolean isBuildCancelRequested(Build build);

	void deleteOutputFiles(Build build);

	void deleteTransformedFiles(Build build);

	/**
	 * Cleanup partial build artifacts before retrying the same buildId.
	 * Preserves only manifest and configuration files.
	 */
	void cleanupForRetry(Build build);

	/**
	 * Persist the current retry attempt count as an S3 marker object under the build directory.
	 * This is stored as a single overwritten marker of the form "retry-count:{n}".
	 */
	void updateRetryCountMarker(Build build, int retryCount) throws IOException;

	InputStream getBuildInputGatherReportStream(Build build);

	boolean isDerivativeProduct(Build build);

	void updatePreConditionCheckReport(Build build) throws IOException;

	void updatePostConditionCheckReport(Build build, Object object) throws IOException;

	InputStream getPreConditionCheckReportStream(Build build);

	List<PreConditionCheckReport> getPreConditionCheckReport(final Build build) throws IOException;

	List<PreConditionCheckReport> getPreConditionCheckReport(final String reportPath) throws IOException;

	List<PreConditionCheckReport> getPreConditionCheckReport(String bucketName, String reportPath) throws IOException;

	InputStream getPostConditionCheckReportStream(Build build);

	List<PostConditionCheckReport> getPostConditionCheckReport(final Build build) throws IOException;

	List<PostConditionCheckReport> getPostConditionCheckReport(final String reportPath) throws IOException;

	List<PostConditionCheckReport> getPostConditionCheckReport(final String bucketName, final String reportPath) throws IOException;

	List<String> listClassificationResultOutputFileNames(Build build);

	String putClassificationResultOutputFile(Build build, File file) throws IOException;

	InputStream getClassificationResultOutputFileStream(Build build, String relativeFilePath);

	void updateVisibility(Build build, boolean visibility) throws IOException;

	void putManifestFile(Build build, InputStream inputStream) throws IOException;

	void markBuildAsDeleted(Build build) throws IOException;

	void clearBuildIdsCache();
}