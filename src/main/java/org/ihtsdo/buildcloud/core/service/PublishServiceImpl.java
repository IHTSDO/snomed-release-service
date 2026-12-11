package org.ihtsdo.buildcloud.core.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.Lists;
import io.swagger.v3.core.util.Constants;
import org.apache.commons.lang3.StringUtils;
import org.apache.log4j.MDC;
import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.dao.ReleaseCenterDAO;
import org.ihtsdo.buildcloud.core.dao.helper.S3PathHelper;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.entity.BuildConfiguration;
import org.ihtsdo.buildcloud.core.entity.ReleaseCenter;
import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.buildcloud.core.service.helper.PublishStep;
import org.ihtsdo.buildcloud.core.service.helper.PublishStepTracker;
import org.ihtsdo.buildcloud.core.service.identifier.ExtensionNamespacePermissions;
import org.ihtsdo.buildcloud.core.service.identifier.client.IdServiceRestClient;
import org.ihtsdo.buildcloud.core.service.identifier.client.SchemeIdType;
import org.ihtsdo.buildcloud.telemetry.client.TelemetryStream;
import org.ihtsdo.otf.dao.s3.S3Client;
import org.ihtsdo.otf.dao.s3.helper.FileHelper;
import org.ihtsdo.otf.rest.client.RestClientException;
import org.ihtsdo.otf.rest.client.terminologyserver.SnowstormRestClient;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.Branch;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.ihtsdo.otf.rest.exception.BadRequestException;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.ihtsdo.otf.rest.exception.EntityAlreadyExistsException;
import org.ihtsdo.otf.rest.exception.ResourceNotFoundException;
import org.ihtsdo.otf.utils.FileUtils;
import org.ihtsdo.snomed.util.rf2.schema.ComponentType;
import org.ihtsdo.snomed.util.rf2.schema.FileRecognitionException;
import org.ihtsdo.snomed.util.rf2.schema.SchemaFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snomed.module.storage.ModuleMetadata;
import org.snomed.module.storage.ModuleStorageCoordinator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StreamUtils;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.ihtsdo.buildcloud.core.service.PermissionServiceCache.BRANCH_ROOT;

@Service
@Transactional
public class PublishServiceImpl implements PublishService {
	private static final Logger LOGGER = LoggerFactory.getLogger(PublishServiceImpl.class);
	public static final String EXTENSION_BRANCH_PREFIX = "MAIN/SNOMEDCT-";
	public static final String SLASH = "/";

	private final FileHelper srsFileHelper;

	private static final Cache<String, PublishStepTracker> publishStepTrackerMap = CacheBuilder.newBuilder()
			.expireAfterWrite(1, TimeUnit.DAYS)
			.build();

	@Value("${srs.build.offlineMode}")
	private boolean offlineMode;

	@Value("${srs.published.releases.storage.path}")
	private String publishedReleasesStoragePath;

	@Value("${srs.publish.job.storage.path}")
	private String publishJobStoragePath;

	@Value("${srs.build.versioned-content.bucketName}")
	private String versionedContentBucket;

	@Value("${srs.build.versioned-content.path}")
	private String versionedContentPath;

	@Value("${srs.storage.bucketName}")
	private String storageBucketName;

	@Value("${srs.publish.batch.size}")
	private int BATCH_SIZE;

	@Autowired
	private TermServerService termServerService;

	@Autowired
	private S3PathHelper s3PathHelper;

	@Autowired
	private IdServiceRestClient idRestClient;

	@Autowired
	private BuildDAO buildDao;

	@Autowired
	private ReleaseCenterDAO releaseCenterDAO;
	
	@Autowired
	private SchemaFactory schemaFactory;

	@Autowired
	private ModuleStorageCoordinator moduleStorageCoordinator;

	@Autowired
	private ModuleStorageCoordinatorCache moduleStorageCoordinatorCache;

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	private static final int MAX_FAILURE = 100;

	private record ReleaseFile(String releaseFileName, String md5FileName) {}

	@Autowired
	public PublishServiceImpl(@Value("${srs.storage.bucketName}") final String storageBucketName,
			final S3Client s3Client) {
		this.srsFileHelper = new FileHelper(storageBucketName, s3Client);
	}

	@Override
	public List<String> getPublishedPackages(final ReleaseCenter releaseCenter) {
		List<String> allFiles = srsFileHelper.listFiles(s3PathHelper.getPublishJobDirectoryPath(releaseCenter.getBusinessKey()));
		return allFiles.stream().filter(file -> file.endsWith(RF2Constants.ZIP_FILE_EXTENSION)).collect(Collectors.toList());
	}

	@Override
	public List<Build> findPublishedBuilds(String releaseCenterKey, String productKey) throws ResourceNotFoundException {
		List<Build> builds = buildDao.findAllDesc(releaseCenterKey, productKey, null, null, true, null);
		return builds.stream().filter(item -> item.getTags() != null && item.getTags().contains(Build.Tag.PUBLISHED)).toList();
	}

	@Override
	public Map<String, String> getPublishedBuildPathMap(String releaseCenterKey, String productKey) {
		Map<String, String> buildPathMap = new HashMap<>();
		List<Build> publishedBuilds = this.findPublishedBuilds(releaseCenterKey, productKey);
		for (Build build : publishedBuilds) {
			buildPathMap.put(build.getId(), storageBucketName + S3PathHelper.SEPARATOR + s3PathHelper.getBuildPath(build).toString());
		}
		return buildPathMap;
	}

	@Override
	@Async("securityContextAsyncTaskExecutor")
	public void publishBuildAsync(Build build, boolean publishComponentIds, String env) {
		try {
			this.publishBuild(build, false, publishComponentIds, env);
		} catch (Exception e) {
			LOGGER.error("An error occurs while publishing the build {}. Error message: {}", build.getId(), e.getMessage());
		}
	}

	@Override
	public PublishStepTracker getPublishStepTracker(Build build) {
		String buildKey = getBuildUniqueKey(build);
        return publishStepTrackerMap.getIfPresent(buildKey);
    }

	@Override
	public void validateBuildIsPublishable(Build build) throws BusinessServiceException {
		BuildConfiguration configuration = build.getConfiguration();
		if (configuration == null) {
			return;
		}
		List<String> reasons = new ArrayList<>();
		if (configuration.isLoadTermServerData()
				&& SnowstormRestClient.ExportCategory.UNPUBLISHED.name().equals(configuration.getExportType())) {
			reasons.add("Export Type is Unpublished");
		}
		if (configuration.isBetaRelease()) {
			reasons.add("Beta Release is enabled");
		}
		if (!reasons.isEmpty()) {
			throw new BadRequestException("Build " + build.getId() + " cannot be published because it is a PreProduction, Beta or Alpha build ("
					+ String.join(" and ", reasons) + ").");
		}
	}

	@Override
	public void publishBuild(final Build build, boolean isRegressionTestBuild, boolean publishComponentIds, String env) throws BusinessServiceException, IOException {
		if (!isRegressionTestBuild) {
			validateBuildIsPublishable(build);
		}
		String buildKey = getBuildUniqueKey(build);
		if (isPublishAlreadyRunning(buildKey)) {
			LOGGER.warn("Publish already running for build {}", build.getUniqueId());
			return;
		}

		boolean telemetryStarted = false;
		PublishStepTracker stepTracker = null;
		try {
			// Capture publish step logging in the existing build_log.txt (appends via TelemetryProcessor).
			TelemetryStream.start(LOGGER, buildDao.getTelemetryBuildLogFilePath(build));
			telemetryStarted = true;
			MDC.put(BuildService.MDC_BUILD_KEY, build.getUniqueId());

			LOGGER.info("===== PUBLISH STARTED =====");
			LOGGER.info("Start publishing for build {} (regressionTest={}, publishComponentIds={}, env={})",
					build.getUniqueId(), isRegressionTestBuild, publishComponentIds, env);

			stepTracker = initializePublishStepTracker(buildKey);
			ReleaseFile releaseFiles = findAndValidateReleaseFiles(build, publishComponentIds, stepTracker);
			if (releaseFiles.releaseFileName() != null) {
				if (!isRegressionTestBuild) {
					publishReleaseFile(build, releaseFiles, publishComponentIds, stepTracker);
				}
				performPostPublishingSteps(build, isRegressionTestBuild, releaseFiles, env, stepTracker);
			}
			LOGGER.info("===== PUBLISH {} =====", stepTracker.getOverallStatus());
		} catch (Exception e) {
			LOGGER.error("Failed to publish the build {}. Error: {}", build.getUniqueId(), e.getMessage(), e);
			throw e;
		} finally {
			if (stepTracker != null) {
				stepTracker.logSummary();
			}
			MDC.remove(BuildService.MDC_BUILD_KEY);
			if (telemetryStarted) {
				TelemetryStream.finish(LOGGER);
			}
		}
	}

	private boolean isPublishAlreadyRunning(String buildKey) {
		PublishStepTracker existingTracker = publishStepTrackerMap.getIfPresent(buildKey);
		return existingTracker != null && "RUNNING".equals(existingTracker.getOverallStatus());
	}

	private PublishStepTracker initializePublishStepTracker(String buildKey) {
		PublishStepTracker stepTracker = new PublishStepTracker();
		publishStepTrackerMap.put(buildKey, stepTracker);
		return stepTracker;
	}

	private ReleaseFile findAndValidateReleaseFiles(Build build, boolean publishComponentIds, PublishStepTracker stepTracker) throws BusinessServiceException {
		String pkgOutPutDir = s3PathHelper.getBuildOutputFilesPath(build).toString();
		List<String> filesFound;
		PublishStep step1 = stepTracker.startStep("List files in build output directory");
		try {
			filesFound = srsFileHelper.listFiles(pkgOutPutDir);
			stepTracker.markStepSuccess(step1);
		} catch (Exception e) {
			stepTracker.markStepFailed(step1, e.getMessage(), getErrorDetails(e));
			throw e;
		}

		verifyNamespacePublishPermissions(build, pkgOutPutDir, filesFound, publishComponentIds, stepTracker);

		PublishStep step2 = stepTracker.startStep("Extract release files (zip and MD5) from file list");
		ReleaseFile releaseFiles = getReleaseFiles(filesFound);
		if (releaseFiles.releaseFileName() == null) {
			String errorMessage = "No zip file found for build: " + build.getUniqueId();
			LOGGER.error(errorMessage);
			stepTracker.markStepFailed(step2, errorMessage, Collections.emptyList());
		} else {
			stepTracker.markStepSuccess(step2);
		}
		
		return releaseFiles;
	}

	private void publishReleaseFile(Build build, ReleaseFile releaseFiles, boolean publishComponentIds,
									PublishStepTracker stepTracker)
			throws BusinessServiceException, IOException{
		String fileLock = releaseFiles.releaseFileName().intern();
		synchronized (fileLock) {
			String publishFilePath = s3PathHelper.getPublishJobFilePath(build.getReleaseCenterKey(), releaseFiles.releaseFileName());
			validateReleaseFileWithTracking(build, publishFilePath, stepTracker);


			publishComponentIdsIfNeededWithTracking(build, releaseFiles.releaseFileName(), publishComponentIds, stepTracker);
			copyReleaseFileWithTracking(build, releaseFiles.releaseFileName(), publishFilePath, stepTracker);
			copyMd5FileIfPresentWithTracking(build, releaseFiles.md5FileName(), stepTracker);
			copyExtractedVersionWithTracking(stepTracker, publishFilePath);
		}
	}

	private void copyExtractedVersionWithTracking(PublishStepTracker stepTracker, String publishFilePath) throws IOException {
		PublishStep step = stepTracker.startStep("Upload extracted package to the published directory");
		try {
			publishExtractedVersionOfPackage(publishFilePath, srsFileHelper.getFileStream(publishFilePath));
			stepTracker.markStepSuccess(step);
		} catch (Exception e) {
			stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
			throw e;
		}
	}

	private void validateReleaseFileWithTracking(Build build, String publishFilePath, 
			PublishStepTracker stepTracker) throws EntityAlreadyExistsException {
		PublishStep step = stepTracker.startStep("Validate release file against the published directory");
		try {
			validateReleaseFile(build, publishFilePath);
			stepTracker.markStepSuccess(step);
		} catch (Exception e) {
			stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
			throw e;
		}
	}

	private void publishComponentIdsIfNeededWithTracking(Build build, String releaseFileName, boolean publishComponentIds,
														 PublishStepTracker stepTracker) throws BusinessServiceException {
		PublishStep step = stepTracker.startStep("Publish component IDs");
		if (publishComponentIds) {
			try {
				publishComponentIds(build, releaseFileName, stepTracker, step);
				stepTracker.markStepSuccess(step);
			} catch (Exception e) {
				stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
				throw e;
			}
		} else {
			stepTracker.markStepSkipped(step, "Skipped because publishComponentIds was false for this publish request");
		}
	}

	private void copyReleaseFileWithTracking(Build build, String releaseFileName,
			String publishFilePath, PublishStepTracker stepTracker) {
		PublishStep step1 = stepTracker.startStep("Copy release file to the published directory");
		try {
			String outputFileFullPath = s3PathHelper.getBuildOutputFilePath(build, releaseFileName);
			srsFileHelper.copyFile(outputFileFullPath, publishFilePath);
			LOGGER.info("Release file: {} is copied to the published path: {}", releaseFileName, publishFilePath);
			stepTracker.markStepSuccess(step1);
		} catch (Exception e) {
			stepTracker.markStepFailed(step1, e.getMessage(), getErrorDetails(e));
			throw e;
		}
	}

	private void performPostPublishingSteps(Build build, boolean isRegressionTestBuild, ReleaseFile releaseFiles,
											String env, PublishStepTracker stepTracker) throws BusinessServiceException, IOException {
		if (!isRegressionTestBuild) {
			uploadToOldVersionedContentDirectory(s3PathHelper.getBuildOutputFilePath(build, releaseFiles.releaseFileName()), releaseFiles.releaseFileName(), env, stepTracker);
			uploadToNewVersionedContentDirectory(build, releaseFiles, stepTracker);
			updateCodeSystemVersionIfNeeded(build, releaseFiles.releaseFileName(), stepTracker);
		}
		addPublishedTagToBuild(build, stepTracker);
		markPublishAsComplete(stepTracker);
	}

	private void markPublishAsComplete(PublishStepTracker stepTracker) {
		PublishStep step = stepTracker.startStep("Publishing process complete");
		stepTracker.markStepSuccess(step);
	}

	private void copyMd5FileIfPresentWithTracking(Build build, String md5FileName,
												  PublishStepTracker stepTracker) {
		PublishStep step = stepTracker.startStep("Copy MD5 file to the published directory");
		if (md5FileName != null) {
			try {
				copyMd5FileToPublishedDirectory(build, md5FileName);
				stepTracker.markStepSuccess(step);
			} catch (Exception e) {
				stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
				throw e;
			}
		} else {
			stepTracker.markStepSkipped(step, "No MD5 file was found alongside the release package in build output");
		}
	}

	private void uploadToNewVersionedContentDirectory(Build build, ReleaseFile releaseFiles,
													  PublishStepTracker stepTracker) throws BusinessServiceException {
		PublishStep step = stepTracker.startStep("Upload release file to the new versioned content directory");
		if (!Boolean.TRUE.equals(offlineMode)) {
			try {
				uploadReleaseFileToNewVersionedContentBucket(build, releaseFiles, releaseFiles.md5FileName());
				stepTracker.markStepSuccess(step);
			} catch (Exception e) {
				stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
				throw e;
			}
		} else {
			stepTracker.markStepSkipped(step, "Skipped because OfflineMode is enabled");
		}
	}

	private void updateCodeSystemVersionIfNeeded(Build build, String releaseFileName, 
			PublishStepTracker stepTracker) throws BusinessServiceException {
		PublishStep step = stepTracker.startStep("Update code system version");
		if (!build.getConfiguration().isBetaRelease() && !StringUtils.isEmpty(build.getConfiguration().getBranchPath()) && !Boolean.TRUE.equals(offlineMode)) {
			try {
				updateCodeSystemVersion(build, releaseFileName);
				stepTracker.markStepSuccess(step);
			} catch (Exception e) {
				stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
				throw e;
			}
		} else {
			stepTracker.markStepSkipped(step, skipUpdateCodeSystemVersionComment(build));
		}
	}

	private void addPublishedTagToBuild(Build build, PublishStepTracker stepTracker) throws IOException {
		PublishStep step = stepTracker.startStep("Add PUBLISHED tag to build");
		try {
			buildDao.addTag(build, Build.Tag.PUBLISHED);
			stepTracker.markStepSuccess(step);
		} catch (Exception e) {
			stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
			throw e;
		}
	}

	private String skipUpdateCodeSystemVersionComment(Build build) {
		if (build.getConfiguration().isBetaRelease()) {
			return "Skipped because of beta release build";
		}
		if (StringUtils.isEmpty(build.getConfiguration().getBranchPath())) {
			return "Skipped because the branch path is not configured";
		}
		if (Boolean.TRUE.equals(offlineMode)) {
			return "Skipped because Offline mode is enabled";
		}
		return "";
	}

	private void uploadReleaseFileToNewVersionedContentBucket(Build build, ReleaseFile releaseFiles, String md5Filename) throws BusinessServiceException {
		String branchPath = build.getConfiguration().getBranchPath();
		String shortName = null;
		if (!StringUtils.isEmpty(branchPath)) {
			shortName = getShortNameFromBranch(branchPath);
		} else {
			List<CodeSystem> codeSystems = termServerService.getCodeSystems();
			ReleaseCenter releaseCenter = releaseCenterDAO.find(build.getReleaseCenterKey());
			CodeSystem codeSystem = codeSystems.stream().filter(item -> releaseCenter.getCodeSystem().equals(item.getShortName()))
					.findAny()
					.orElse(null);
			if (codeSystem != null) {
				shortName = getShortNameFromBranch(codeSystem.getBranchPath());
			}
		}

		if (shortName == null) {
			throw new BusinessServiceException("Cannot upload to versioned content bucket as shortName is unknown");
		}
		try {
			File releaseFile = new File(releaseFiles.releaseFileName());
			File md5File = md5Filename != null ? new File(md5Filename) : null;
			try {
				try (InputStream inputFileStream = srsFileHelper.getFileStream(s3PathHelper.getBuildOutputFilePath(build, releaseFiles.releaseFileName()));
					 FileOutputStream out = new FileOutputStream(releaseFile)) {
					StreamUtils.copy(inputFileStream, out);
				}
				if (md5Filename != null) {
					try (InputStream inputFileStream = srsFileHelper.getFileStream(s3PathHelper.getBuildOutputFilePath(build, md5Filename));
						 FileOutputStream out = new FileOutputStream(md5File)) {
						StreamUtils.copy(inputFileStream, out);
					}
				}
				String moduleId = getModuleId(build);
				//We only upload to the MSC when publishing
				moduleStorageCoordinator.upload(shortName, moduleId, build.getConfiguration().getEffectiveTimeSnomedFormat(), releaseFile, md5File, true);
				moduleStorageCoordinatorCache.clearCachedReleases();
			} finally {
				org.apache.commons.io.FileUtils.forceDelete(releaseFile);
				if (md5File != null) {
					org.apache.commons.io.FileUtils.forceDelete(md5File);
				}
			}
		} catch (Exception e) {
			throw new BusinessServiceException("Cannot upload to the new versioned content bucket", e);
		}
	}

	public Map<String, Object> getBranchMetadataIncludeInherited(String path) throws RestClientException {
		Map<String, Object> mergedMetadata = null;
		List<String> stackPaths = getBranchPathStack(path);
		for (String stackPath : stackPaths) {
			final Branch branch = termServerService.getBranch(stackPath);
			final Map<String, Object> metadata = branch.getMetadata();
			if (mergedMetadata == null) {
				mergedMetadata = metadata;
			} else {
				// merge metadata
				for (String key : metadata.keySet()) {
					if (!key.equals("lock") || stackPath.equals(path)) { // Only copy lock info from the deepest branch
						mergedMetadata.put(key, metadata.get(key));
					}
				}
			}
		}
		return mergedMetadata;
	}

	private List<String> getBranchPathStack(String path) {
		List<String> paths = new ArrayList<>();
		paths.add(path);
		int index;
		while ((index = path.lastIndexOf(SLASH)) != -1) {
			path = path.substring(0, index);
			paths.add(path);
		}
		return Lists.reverse(paths);
	}

	private static ReleaseFile getReleaseFiles(List<String> filesFound) {
		String releaseFileName = null;
		String md5FileName = null;
		for (String fileName : filesFound) {
			if (releaseFileName == null && FileUtils.isZip(fileName)) {
				releaseFileName = fileName;
				//only one zip file per package
			}
			if (md5FileName == null && FileUtils.isMD5(fileName)) {
				//expected to be only one MD5 file.
				md5FileName = fileName;
			}
		}
		return new ReleaseFile(releaseFileName, md5FileName);
	}



	private void validateReleaseFile(Build build, String publishFilePath) throws EntityAlreadyExistsException {
		// verify if the published file already exists for this product
		if (srsFileHelper.exists(publishFilePath)) {
			String errorMessage = publishFilePath + " has already been published for Release Center " + build.getReleaseCenterKey() + " (" + build.getCreationTime() + ")";
			throw new EntityAlreadyExistsException(errorMessage);
		}
	}

	private void publishComponentIds(Build build, String releaseFileName, PublishStepTracker stepTracker, PublishStep step) throws BusinessServiceException {
		LOGGER.info("Start publishing component ids for product {}  with build id {} ", build.getProductKey(), build.getId());
		String buildOutputDir = s3PathHelper.getBuildOutputFilesPath(build).toString();
		boolean isBetaRelease = build.getConfiguration().isBetaRelease();
		publishComponentIds(srsFileHelper, buildOutputDir, isBetaRelease, releaseFileName, stepTracker, step);
		LOGGER.info("End publishing component ids for product {}  with build id {} ", build.getProductKey(), build.getId());
	}

	private void copyMd5FileToPublishedDirectory(Build build, String md5FileName) {
		String source = s3PathHelper.getBuildOutputFilePath(build, md5FileName);
		String target = s3PathHelper.getPublishJobFilePath(build.getReleaseCenterKey(), md5FileName);
		srsFileHelper.copyFile(source, target);
		LOGGER.info("MD5 file: {} is copied to the published path: {}", md5FileName, target);
	}

	private void updateCodeSystemVersion(Build build, String releaseFileName) throws BusinessServiceException {
		try {
			List<CodeSystem> codeSystems = termServerService.getCodeSystems();
			String branchPath = build.getConfiguration().getBranchPath();
			String codeSystemBranch;
			if (branchPath.startsWith(EXTENSION_BRANCH_PREFIX)) {
				String[] split = branchPath.split(SLASH);
				codeSystemBranch = split[0] + SLASH + split[1];
			} else {
				codeSystemBranch = BRANCH_ROOT;
			}
			List<CodeSystem> filteredCodeSystems = codeSystems.stream().filter(item -> item.getBranchPath().equals(codeSystemBranch))
					.toList();
			for (CodeSystem item : filteredCodeSystems) {
				LOGGER.info("Update the release package for Code System Version: {}, {}, {}", item.getShortName(), build.getConfiguration().getEffectiveTimeSnomedFormat(), releaseFileName);
				termServerService.updateCodeSystemVersionPackage(item.getShortName(), build.getConfiguration().getEffectiveTimeSnomedFormat(), releaseFileName);
			}
		} catch (Exception e) {
			throw new BusinessServiceException("Failed to update Code System Version Package.", e);
		}
	}

	@Override
	public void publishAdHocFile(ReleaseCenter releaseCenter, InputStream inputStream, String originalFilename, long size, boolean publishComponentIds) throws BusinessServiceException {
		//We're expecting a zip file only
		if (!FileUtils.isZip(originalFilename)) {
			throw new BadRequestException("File " + originalFilename + " is not named as a zip archive");
		}

		File tempZipFile = null;
		try {
			//Synchronize on the product to protect against double uploads
			// Internalize the filename so we can use it as a synchronization object
			String fileLock = originalFilename.intern();
			synchronized (fileLock) {
				// Does a published file already exist for this product?
				String publishFilePath = s3PathHelper.getPublishJobFilePath(releaseCenter.getBusinessKey(), originalFilename);
				if (srsFileHelper.exists(publishFilePath)) {
					throw new EntityAlreadyExistsException(publishFilePath + " has already been published for Release Center " + releaseCenter.getName());
				}
				
				LOGGER.debug("Reading stream to temp file");
				tempZipFile = Files.createTempFile(getClass().getCanonicalName(), ".zip").toFile();
				copyToTempZip(inputStream, tempZipFile);

				if (publishComponentIds && !offlineMode) {
					verifyAdHocNamespacePermissions(tempZipFile, originalFilename);
				}

				// Upload file
				LOGGER.info("Uploading package to {}", publishFilePath);
				srsFileHelper.putFile(new FileInputStream(tempZipFile), size, publishFilePath);
				//Also upload the extracted version of the archive for random access performance improvements
				publishExtractedVersionOfPackage(publishFilePath, new FileInputStream(tempZipFile));
				
				// publish component ids
				if (publishComponentIds) {
					boolean isBetaRelease = originalFilename.startsWith(RF2Constants.BETA_RELEASE_PREFIX);
					String publishFileExtractedDir = publishFilePath.replace(".zip", SLASH);
					LOGGER.info("Start publishing component ids for published file {} ", originalFilename);
					publishComponentIds(srsFileHelper, publishFileExtractedDir, isBetaRelease, originalFilename, null, null);
					LOGGER.info("End publishing component ids for published file {} ", originalFilename);
				}
			}
		} catch (IOException e) {
			throw new BusinessServiceException("Failed to publish ad-hoc file.", e);
		} finally {
			// Delete temp zip file
			if (tempZipFile != null && tempZipFile.isFile()) {
				if (!tempZipFile.delete()) {
					LOGGER.warn("Failed to delete file {}", tempZipFile.getAbsolutePath());
				}
			}
		}
	}

	@Override
	// Check if previously published release file exists
	// For scenarios in UAT and DEV where we use locally published release packages for a new build,
	// if the file is not found in ${srs.published.releases.storage.path}, then look in ${srs.publish.job.storage.path}
	public boolean exists(final ReleaseCenter releaseCenter, final String targetFileName) {
		String path = s3PathHelper.getPublishedReleasesFilePath(releaseCenter.getBusinessKey(), targetFileName);
		LOGGER.info("Check if published file exists for path {} in storage bucket", path);
		boolean exists = srsFileHelper.exists(path);

		if (!exists && !publishedReleasesStoragePath.equals(publishJobStoragePath)) {
			path = s3PathHelper.getPublishJobFilePath(releaseCenter.getBusinessKey(), targetFileName);
			LOGGER.info("Check if published file exists for path {} in storage bucket", path);
			exists = srsFileHelper.exists(path);
		}
		return exists;
	}

	/**
	 * Checks if a release file exists in the Module Storage Coordinator (MSC).
	 *
	 * @param releasePackage the name of the release file to check for existence
	 * @return true if the release file exists in MSC, false otherwise
	 */
	public boolean isReleaseFileExistInMSC(String releasePackage) {
		try {
			// Get all releases from MSC
			Map<String, List<ModuleMetadata>> allReleasesMap = moduleStorageCoordinatorCache.getAllReleases();
			List<ModuleMetadata> allModuleMetadata = new ArrayList<>();
			allReleasesMap.values().forEach(allModuleMetadata::addAll);
			return allModuleMetadata.stream().anyMatch(item -> item.getFilename().equals(releasePackage));
		} catch (Exception e) {
			LOGGER.error("Error checking release file existence in MSC: {}", e.getMessage());
			return false;
		}
	}

	// Publish extracted entries in a directory of the same name
	private void publishExtractedVersionOfPackage(final String publishFilePath, final InputStream fileStream) throws IOException {
		String zipExtractPath = publishFilePath.replace(".zip", S3PathHelper.SEPARATOR);
		LOGGER.info("Start: Upload extracted package to {}", zipExtractPath);
		try (ZipInputStream zipInputStream = new ZipInputStream(fileStream)) {
			ZipEntry entry;
			zipInputStream.closeEntry();
			while ((entry = zipInputStream.getNextEntry()) != null) {
				if (!entry.isDirectory()) {
					String name = entry.getName();

					// Copy to temp file first to prevent zip input stream being closed
					File tempFile = Files.createTempFile(getClass().getCanonicalName(), "zip-entry").toFile();
					try (FileOutputStream out = new FileOutputStream(tempFile)) {
						StreamUtils.copy(zipInputStream, out);
					}

					String targetFilePath = zipExtractPath + name;
					try (FileInputStream tempEntryInputStream = new FileInputStream(tempFile)) {
						srsFileHelper.putFile(tempEntryInputStream, entry.getSize(), targetFilePath);
					}
					if (!tempFile.delete()) {
						LOGGER.warn("Failed to delete file {}", tempFile.getAbsolutePath());
					}
				}
			}
		}
		LOGGER.info("Finish: Upload extracted package to {}", zipExtractPath);
	}

	
	private void publishComponentIds(FileHelper fileHelper, String fileRootPath, boolean isBetaRelease, String releaseFileName, PublishStepTracker stepTracker, PublishStep step) throws BusinessServiceException {
		try {
			logInToIdService();
			List<String> filesFound = fileHelper.listFiles(fileRootPath);
			LOGGER.info("Total files found {} from file path {}", filesFound.size(), fileRootPath);
			LOGGER.info("isBetaRelease flag is set to {}", isBetaRelease);
			
			for (String fileName : filesFound) {
					if (fileName.endsWith(RF2Constants.TXT_FILE_EXTENSION) && fileName.contains(RF2Constants.DELTA)) {
						String filenameToCheck = resolvedDeltaFileName(fileName, isBetaRelease);
						if (filenameToCheck.startsWith(RF2Constants.SCT2)) {
							publishSctComponentIds(fileHelper, fileRootPath, fileName, filenameToCheck, releaseFileName, stepTracker, step);
						}
						if (filenameToCheck.startsWith(RF2Constants.DER2) && filenameToCheck.contains(RF2Constants.SIMPLE_MAP_FILE_IDENTIFIER)) {
							publishLegacyComponentIds(fileHelper, fileRootPath, fileName, releaseFileName);
						}
					}
			}
		} finally {
			logOutOfIdService();
		}
	}

	private void logInToIdService() throws BusinessServiceException {
		try {
			idRestClient.logIn();
		} catch (RestClientException e) {
			throw new BusinessServiceException("Failed to logIn to the id service", e);
		}
	}

	private void copyToTempZip(InputStream inputStream, File tempZipFile) throws IOException {
		try (InputStream in = inputStream; OutputStream out = new FileOutputStream(tempZipFile)) {
			StreamUtils.copy(in, out);
		}
	}

	private void publishLegacyComponentIds(FileHelper fileHelper, String fileRootPath, String fileName, String releaseFileName) throws BusinessServiceException {
		try {
			publishLegacyIds(fileHelper.getFileStream(fileRootPath + fileName), fileName, releaseFileName);
		} catch (IOException | RestClientException e) {
			throw new BusinessServiceException("Failed to publish LegacyIds for file:" + fileName, e);
		}
	}

	private void publishSctComponentIds(FileHelper fileHelper, String fileRootPath, String fileName, String filenameToCheck,
			String releaseFileName, PublishStepTracker stepTracker, PublishStep step) throws BusinessServiceException {
		try {
			if (isSctComponentDeltaFile(filenameToCheck)) {
				publishSctIds(fileHelper.getFileStream(fileRootPath + fileName), fileName, releaseFileName, stepTracker, step);
			}
		} catch (IOException | RestClientException | FileRecognitionException e) {
			throw new BusinessServiceException("Failed to publish SctIDs for file:" + fileName, e);
		}
	}

	private void verifyAdHocNamespacePermissions(File releasePackage, String originalFilename) throws BusinessServiceException {
		try {
			boolean isBetaRelease = originalFilename.startsWith(RF2Constants.BETA_RELEASE_PREFIX);
			Set<String> requiredNamespaces = collectExtensionNamespacesFromZip(releasePackage, isBetaRelease);
			assertExtensionNamespacesPermitted(requiredNamespaces);
		} catch (IOException | FileRecognitionException e) {
			throw new BusinessServiceException("Failed to verify permissions to publish to namespaces.", e);
		}
	}

	private Map<SchemeIdType, Collection<String>> getLegacyIdsFromFile(final InputStream inputStream) throws IOException {
		Map<SchemeIdType, Collection<String>> result = new HashMap<>();
		result.put(SchemeIdType.CTV3ID, new HashSet<>());
		result.put(SchemeIdType.SNOMEDID, new HashSet<>());
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, RF2Constants.UTF_8))) {
			String line;
			boolean isFirstLine = true;
			while ((line = reader.readLine()) != null) {
				if (isFirstLine) {
					isFirstLine = false;
					continue;
				}
				String[] columnValues = line.split(RF2Constants.COLUMN_SEPARATOR,-1);
				String refSetId = columnValues[4];
				String mapTarget = columnValues[6];
				if (mapTarget == null || mapTarget.isEmpty()) {
					LOGGER.warn("Found map target is null or empty for refsetId:" + refSetId);
					continue;
				}
				if (RF2Constants.CTV3_ID_REFSET_ID.equals(refSetId)) {
					result.get(SchemeIdType.CTV3ID).add(mapTarget);
				} else if (RF2Constants.SNOMED_ID_REFSET_ID.equals(refSetId)) {
					result.get(SchemeIdType.SNOMEDID).add(mapTarget);
				}
			}
		} 
		return result;
	}
	
	private void publishLegacyIds(final InputStream inputFileStream, String filename, String buildId) throws IOException, RestClientException {
		Map<SchemeIdType, Collection<String>> result = getLegacyIdsFromFile(inputFileStream);
		for (SchemeIdType type : result.keySet()) {
			int publishedIdCounter = 0;
			int assignedIdCounter = 0;
			List<String> batchJob = null;
			int counter = 0;
			for (String legacyId : result.get(type)) {
				if (batchJob == null) {
					batchJob = new ArrayList<>();
				}
				batchJob.add(legacyId);
				counter++;
				if (counter % BATCH_SIZE == 0 || counter == result.get(type).size()) {
					Map<String,String> idStatusMap = idRestClient.getStatusForSchemeIds(type, batchJob);
					List<String> idsAssigned = new ArrayList<>();
					for (String id : idStatusMap.keySet()) {
						String status = idStatusMap.get(id);
						if (IdServiceRestClient.ID_STATUS.ASSIGNED.getName().equalsIgnoreCase(status)) {
							idsAssigned.add(id);
						} else if (IdServiceRestClient.ID_STATUS.PUBLISHED.getName().equalsIgnoreCase(status)) {
							publishedIdCounter++;
						}
					}
					if (!idsAssigned.isEmpty()) {
						assignedIdCounter += idsAssigned.size();
						idRestClient.publishSchemeIds(idsAssigned, type, buildId);
					}
					batchJob = null;
				}
			}
			LOGGER.info("Found total {} ids {} in file {} with assigned status: {} and published status: {}", 
					type, result.get(type).size(), filename, assignedIdCounter, publishedIdCounter);
		}
	}

	private void publishSctIds(InputStream inputFileStream, String filename, String buildId, PublishStepTracker stepTracker, PublishStep step) throws IOException, RestClientException {
		Set<Long> sctIds = getSctIdsFromFile(inputFileStream);
		List<Long> batchJob = null;
		int counter = 0;
		int publishedAlreadyCounter = 0;
		int assignedStatusCounter = 0;
		int availableStatusCounter = 0;
		List<Long> deprecatedStatusIds = new ArrayList<>();
		List<Long> otherStatusIds = new ArrayList<>();
		for (Long id : sctIds) {
			if (batchJob == null) {
				batchJob = new ArrayList<>();
			}
			batchJob.add(id);
			counter++;
			if (counter % BATCH_SIZE == 0 || counter == sctIds.size()) {
				Map<Long,String> sctIdStatusMap = idRestClient.getStatusForSctIds(batchJob);
				if (batchJob.size() != sctIdStatusMap.size()) {
					LOGGER.warn("Total sctids requested {} but total status returned {}", batchJob.size(),sctIdStatusMap.size());
				}
				List<Long> assignedIds = new ArrayList<>();
				List<Long> availableOrReservedIds = new ArrayList<>();
				for (Long sctId : batchJob) {
					String status = sctIdStatusMap.get(sctId);
					if (IdServiceRestClient.ID_STATUS.ASSIGNED.getName().equalsIgnoreCase(status)) {
						assignedStatusCounter++;
						assignedIds.add(sctId);
					} else if (IdServiceRestClient.ID_STATUS.PUBLISHED.getName().equalsIgnoreCase(status)) {
						publishedAlreadyCounter++;
					} else if (IdServiceRestClient.ID_STATUS.AVAILABLE.getName().equalsIgnoreCase(status)
							|| IdServiceRestClient.ID_STATUS.RESERVED.getName().equalsIgnoreCase(status)) {
						availableStatusCounter++;
						availableOrReservedIds.add(sctId);
					} else if (IdServiceRestClient.ID_STATUS.DEPRECATED.getName().equalsIgnoreCase(status)) {
						deprecatedStatusIds.add(sctId);
					} else {
						otherStatusIds.add(sctId);
					}
				}
				if (!assignedIds.isEmpty()) {
					processPublishSctids(filename, buildId, assignedIds, stepTracker, step);
				}
				if (!availableOrReservedIds.isEmpty()) {
					Map<String,List<Long>> sctIdsByNamespaceMap = groupSctIdsByNamespace(availableOrReservedIds);
					List<Long> registeredSctids = new ArrayList<>();
					for (Map.Entry<String,List<Long>> entry : sctIdsByNamespaceMap.entrySet()) {
						registeredSctids.addAll(idRestClient.registerSctIds(entry.getValue(), null, Integer.valueOf(entry.getKey()), buildId));
					}
					if (!registeredSctids.isEmpty()) {
						List<Long> succeedSctids = processPublishSctids(filename, buildId, registeredSctids, stepTracker, step);
						availableOrReservedIds.removeAll(succeedSctids);
					}
					if (!availableOrReservedIds.isEmpty()) {
						int firstNCount = Math.min(availableOrReservedIds.size(), MAX_FAILURE);
						String message = String.format("Total sctIds %s in file %s that are available or reserved but cannot be moved to published. For example: %s", availableOrReservedIds.size(), filename, availableOrReservedIds.subList(0, firstNCount).stream().map(String::valueOf).collect(Collectors.joining(",")));
						LOGGER.error(message);
						if (stepTracker != null && step != null) {
							stepTracker.addStepWarning(step, message);
						}
					}
				}
				batchJob = null;
			}
		}

		LOGGER.info("Found total sctIds {} in file {} with available status {}, deprecated status {},  assigned status {} , published status {} and other status {}",
				sctIds.size(), filename, availableStatusCounter, deprecatedStatusIds.size(), assignedStatusCounter, publishedAlreadyCounter, otherStatusIds.size());
		if (!deprecatedStatusIds.isEmpty()) {
			int firstNCount = Math.min(deprecatedStatusIds.size(), MAX_FAILURE);
			String message = String.format("Total sctIds %s in file %s that are deprecated. Therefore they can not be published. For example: %s", deprecatedStatusIds.size(), filename, deprecatedStatusIds.subList(0, firstNCount).stream().map(String::valueOf).collect(Collectors.joining(",")));
			LOGGER.error(message);
			if (stepTracker != null && step != null) {
				stepTracker.addStepWarning(step, message);
			}
		}
		if (!otherStatusIds.isEmpty()) {
			int firstNCount = Math.min(otherStatusIds.size(), MAX_FAILURE);
            String message = String.format("Total sctIds %s in file %s that are not available or assigned or published or deprecated. Therefore they can not be published. For example: %s", otherStatusIds.size(), filename, otherStatusIds.subList(0, firstNCount).stream().map(String::valueOf).collect(Collectors.joining(",")));
			LOGGER.error(message);
			if (stepTracker != null && step != null) {
				stepTracker.addStepWarning(step, message);
			}
		}
		
	}

	private List<Long> processPublishSctids(String filename, String buildId, List<Long> registeredSctids, PublishStepTracker stepTracker, PublishStep step) throws RestClientException {
		//publishing sctId grouped in batch by namespace id
		Map<String,List<Long>> sctIdsByNamespaceMap = groupSctIdsByNamespace(registeredSctids);
		List<Long> succeedSctids = new ArrayList<>();
		for (Map.Entry<String,List<Long>> entry : sctIdsByNamespaceMap.entrySet()) {
			boolean isSuccessful = idRestClient.publishSctIds(entry.getValue(), Integer.valueOf(entry.getKey()), buildId);
			if (!isSuccessful) {
				String unsuccessfulMsg = String.format("Publishing sctids for file %s is completed with error.", filename);
				LOGGER.error(unsuccessfulMsg);
				if (stepTracker != null && step != null) {
					stepTracker.addStepWarning(step, unsuccessfulMsg);
				}
			} else {
				succeedSctids.addAll(entry.getValue());
			}
		}
		return succeedSctids;
	}

	private Map<String, List<Long>> groupSctIdsByNamespace(List<Long> assignedIds) {
		Map<String, List<Long>> result = new HashMap<>();
		for (Long sctId : assignedIds) {
			String namespaceId = ExtensionNamespacePermissions.fromSctId(String.valueOf(sctId));
			if (namespaceId != null) {
				result.computeIfAbsent(namespaceId, key -> new ArrayList<>()).add(sctId);
			}
		}
		return result;
	}

	private void verifyNamespacePublishPermissions(Build build, String outputDir, List<String> filesFound,
			boolean publishComponentIds, PublishStepTracker stepTracker) throws BusinessServiceException {
		PublishStep step = stepTracker.startStep("Verify permissions to publish to namespaces");
		if (!publishComponentIds) {
			stepTracker.markStepSkipped(step, "Skipped because publishComponentIds was false for this publish request");
			return;
		}
		if (offlineMode) {
			stepTracker.markStepSkipped(step, "Skipped because Offline mode is enabled");
			return;
		}
		try {
			boolean isBetaRelease = build.getConfiguration().isBetaRelease();
			Set<String> requiredNamespaces = collectExtensionNamespaces(outputDir, filesFound, isBetaRelease);
			assertExtensionNamespacesPermitted(requiredNamespaces);
			stepTracker.markStepSuccess(step);
		} catch (BusinessServiceException e) {
			stepTracker.markStepFailed(step, e.getMessage(), Collections.emptyList());
			throw e;
		} catch (Exception e) {
			stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
			throw new BusinessServiceException("Failed to verify permissions to publish to namespaces.", e);
		}
	}

	private void assertExtensionNamespacesPermitted(Set<String> requiredNamespaces) throws BusinessServiceException {
		if (requiredNamespaces.isEmpty()) {
			LOGGER.info("No extension namespaces found in delta files");
			return;
		}
		if (LOGGER.isInfoEnabled()) {
			LOGGER.info("Extension namespaces found in delta files: {}", ExtensionNamespacePermissions.format(requiredNamespaces));
		}
		Set<String> permittedNamespaces;
		try {
			permittedNamespaces = readPermittedNamespaces();
		} catch (RestClientException e) {
			throw new BusinessServiceException(e.getMessage(), e);
		}
		String message = ExtensionNamespacePermissions.missingPermissionMessage(requiredNamespaces, permittedNamespaces);
		if (message != null) {
			LOGGER.error(message);
			throw new BusinessServiceException(message);
		}
		if (LOGGER.isInfoEnabled()) {
			LOGGER.info("CIS account can publish to the extension namespaces found in delta files: {}",
					ExtensionNamespacePermissions.format(requiredNamespaces));
		}
	}

	private Set<String> readPermittedNamespaces() throws RestClientException {
		idRestClient.logIn();
		try {
			return idRestClient.getPermittedNamespaces();
		} finally {
			logOutOfIdService();
		}
	}

	private void logOutOfIdService() {
		try {
			idRestClient.logOut();
		} catch (RestClientException e) {
			LOGGER.warn("Failed to log out the id service", e);
		}
	}

	private Set<String> collectExtensionNamespaces(String fileRootPath, List<String> filesFound, boolean isBetaRelease)
			throws IOException, FileRecognitionException {
		Set<String> namespaces = new HashSet<>();
		for (String fileName : filesFound) {
			if (!isSctComponentDelta(fileName, isBetaRelease)) {
				continue;
			}
			LOGGER.info("Scanning delta file {} for extension namespaces", fileName);
			InputStream inputStream = srsFileHelper.getFileStream(fileRootPath + fileName);
			if (inputStream == null) {
				throw new IOException("Delta file listed in build output was not found: " + fileName);
			}
			ExtensionNamespacePermissions.collectFromDelta(inputStream, namespaces);
		}
		return namespaces;
	}

	private Set<String> collectExtensionNamespacesFromZip(File zipFile, boolean isBetaRelease)
			throws IOException, FileRecognitionException {
		Set<String> namespaces = new HashSet<>();
		try (ZipFile zip = new ZipFile(zipFile)) {
			Enumeration<? extends ZipEntry> entries = zip.entries();
			while (entries.hasMoreElements()) {
				collectExtensionNamespaceFromZipEntry(zip, entries.nextElement(), isBetaRelease, namespaces);
			}
		}
		return namespaces;
	}

	private void collectExtensionNamespaceFromZipEntry(ZipFile zip, ZipEntry entry, boolean isBetaRelease, Set<String> namespaces)
			throws IOException, FileRecognitionException {
		if (entry.isDirectory()) {
			return;
		}
		String entryName = entry.getName();
		if (!isSctComponentDelta(entryName, isBetaRelease)) {
			return;
		}
		LOGGER.info("Scanning delta file {} for extension namespaces", entryName);
		try (InputStream inputStream = zip.getInputStream(entry)) {
			ExtensionNamespacePermissions.collectFromDelta(inputStream, namespaces);
		}
	}

	private boolean isSctComponentDelta(String fileName, boolean isBetaRelease) throws FileRecognitionException {
		if (!fileName.endsWith(RF2Constants.TXT_FILE_EXTENSION) || !fileName.contains(RF2Constants.DELTA)) {
			return false;
		}
		return isSctComponentDeltaFile(resolvedDeltaFileName(fileName, isBetaRelease));
	}

	private boolean isSctComponentDeltaFile(String filenameToCheck) throws FileRecognitionException {
		if (!filenameToCheck.startsWith(RF2Constants.SCT2)) {
			return false;
		}
		ComponentType type = schemaFactory.createSchemaBean(filenameToCheck).getComponentType();
		return ComponentType.REFSET != type && ComponentType.IDENTIFIER != type;
	}

	private String resolvedDeltaFileName(String fileName, boolean isBetaRelease) {
		String filenameToCheck = fileName;
		int separator = Math.max(fileName.lastIndexOf(S3PathHelper.SEPARATOR), fileName.lastIndexOf('\\'));
		if (separator >= 0) {
			filenameToCheck = fileName.substring(separator + 1);
		}
		if (isBetaRelease) {
			filenameToCheck = filenameToCheck.replaceFirst(RF2Constants.BETA_RELEASE_PREFIX, RF2Constants.EMPTY_SPACE);
		}
		return filenameToCheck;
	}

	private Set<Long> getSctIdsFromFile(InputStream inputFileStream) throws IOException {
		Set<Long> sctIds = new HashSet<>();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputFileStream, RF2Constants.UTF_8))) {
			String line;
			boolean isFirstLine = true;
			while ((line = reader.readLine()) != null) {
				if (isFirstLine) {
					isFirstLine = false;
					continue;
				}
				String[] columnValues = line.split(RF2Constants.COLUMN_SEPARATOR,-1);
				sctIds.add(Long.valueOf(columnValues[0]));
			}
		} 
		return sctIds;
	}

	private void uploadToOldVersionedContentDirectory(String releaseFileFullPath, String releaseFileName, String prefix, PublishStepTracker stepTracker) {
		PublishStep step = stepTracker.startStep("Upload release file to the old versioned content directory");
		try {
			StringBuilder outputPathBuilder = new StringBuilder(versionedContentPath);
			if(!versionedContentPath.endsWith(SLASH)) outputPathBuilder.append(SLASH);
			if(StringUtils.isNotBlank(prefix)) outputPathBuilder.append(prefix.toUpperCase()).append("_");
			outputPathBuilder.append(releaseFileName);
			srsFileHelper.copyFile(releaseFileFullPath, versionedContentBucket, outputPathBuilder.toString());
			stepTracker.markStepSuccess(step);
		} catch (Exception e) {
			stepTracker.markStepFailed(step, e.getMessage(), getErrorDetails(e));
			throw e;
		}
	}

	private String getModuleId(Build build) throws RestClientException {
		String moduleId = null;
		if (!StringUtils.isEmpty(build.getConfiguration().getBranchPath())) {
			Map<String, Object> metadata = getBranchMetadataIncludeInherited(build.getConfiguration().getBranchPath());
			moduleId = (String) metadata.get("defaultModuleId");
		}
		if (StringUtils.isEmpty(moduleId) && build.getConfiguration().getExtensionConfig() != null) {
			if (!StringUtils.isEmpty(build.getConfiguration().getExtensionConfig().getDefaultModuleId())) {
				moduleId = build.getConfiguration().getExtensionConfig().getDefaultModuleId();
			} else {
				String moduleIdsStr = build.getConfiguration().getExtensionConfig().getModuleIds();
				if (!StringUtils.isEmpty(moduleIdsStr)) {
					moduleId = moduleIdsStr.split(Constants.COMMA)[0].trim();
				}
			}
		}
		if (StringUtils.isEmpty(moduleId)) {
			moduleId = RF2Constants.INTERNATIONAL_CORE_MODULE_ID;
		}
		return moduleId;
	}

	private String getBuildUniqueKey(Build build) {
		return build.getReleaseCenterKey() + "|" + build.getProductKey() + "|" + build.getId();
	}

	private String getShortNameFromBranch(String branchPath) {
		if (!branchPath.startsWith(BRANCH_ROOT)) {
			return null;
		}

		if (branchPath.startsWith(EXTENSION_BRANCH_PREFIX)) {
			Pattern pattern = Pattern.compile("SNOMEDCT-[^/]+/?");
			Matcher matcher = pattern.matcher(branchPath);

			if (matcher.find()) {
				String snomedSegment = matcher.group();

				snomedSegment = snomedSegment.replace(SLASH, "");
				snomedSegment = snomedSegment.replace("SNOMEDCT-", "");

				return snomedSegment;
			}
		}

		return RF2Constants.INT;
	}

	private List<String> getErrorDetails(Throwable t) {
		List<String> errorDetails = new ArrayList<>();
		Throwable current = t;

		while (current.getCause() != null && current.getCause() != current) {
			current = current.getCause();
			String extracted = extractMessageFromJson(current.getMessage());
			if (extracted != null) {
				errorDetails.add(extracted);
			}
		}
		return errorDetails;
	}

	/**
	 * If the given string is a JSON object and contains a "message" field,
	 * return the value of that field; otherwise return null.
	 */
	private String extractMessageFromJson(String rawMessage) {
		if (rawMessage == null) {
			return null;
		}

		String trimmed = rawMessage.trim();
		// Only attempt JSON parsing for simple object-looking strings
		if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
			return rawMessage;
		}

		try {
			JsonNode root = OBJECT_MAPPER.readTree(trimmed);
			JsonNode messageNode = root.get("message");
			if (messageNode != null && !messageNode.isNull()) {
				return messageNode.asString();
			}
		} catch (Exception e) {
			return rawMessage;
		}

		return rawMessage;
	}
}
