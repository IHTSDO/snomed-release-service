package org.ihtsdo.buildcloud.core.service;

import com.google.common.io.Files;
import org.apache.commons.io.FileUtils;
import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.buildcloud.core.service.classifier.ClassificationServiceRestClient;
import org.ihtsdo.otf.naming.PackageType;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.ihtsdo.otf.rest.exception.ProcessingException;
import org.ihtsdo.otf.utils.ZipFileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class RF2ClassificationService {

	@Autowired
	private ClassificationServiceRestClient classificationRestClient;

	@Autowired
	private BuildDAO buildDAO;

	/** The optional package type tag that the current naming convention appends to the content type, e.g. ConceptEdition. */
	private static final String PACKAGE_TYPE_TAG = Arrays.stream(PackageType.values())
			.map(PackageType::getTag)
			.collect(Collectors.joining("|", "(?:", ")?"));

	private static final Pattern OWL_REFSET_FILE_PATTERN = Pattern.compile(".*_sRefset" + PACKAGE_TYPE_TAG + "_.*OWL.*");

	private static final Pattern MODULE_DEPENDENCY_FILE_PATTERN = Pattern.compile(".*_ssRefset" + PACKAGE_TYPE_TAG + "_.*ModuleDependency.*Delta.*");

	private static final Pattern MRCM_ATTRIBUTE_DOMAIN_DELTA_PATTERN = Pattern.compile(".*_cissccRefset" + PACKAGE_TYPE_TAG + "_.*MRCMAttributeDomainDelta.*");

	private static final Pattern CONCEPT_PATTERN = Pattern.compile(".*_Concept" + PACKAGE_TYPE_TAG + "_.*Delta.*");

	// sct2_RelationshipConcreteValues_Delta or sct2_Relationship_Delta, with or without a package type tag
	private static final Pattern RELATIONSHIP_PATTERN = Pattern.compile(".*_Relationship.*Delta.*");

	private static final Pattern STATED_RELATIONSHIP_PATTERN = Pattern.compile(".*_StatedRelationship" + PACKAGE_TYPE_TAG + "_.*Delta.*");

	private static final Pattern REFSET_FILE_PATTERN = Pattern.compile(".*Refset" + PACKAGE_TYPE_TAG + "_.*");

	public static final String EQUIVALENT_CONCEPT_REFSET = "der2_sRefset_EquivalentConceptSimpleMapDelta";

	private static final Logger LOGGER = LoggerFactory.getLogger(RF2ClassificationService.class);

	private static final String ERROR_MSG_FORMAT = "Inconsistencies found in %s file in classification results " +
			"- expected 0 records but found %d records from classification service." +
			" Please see detailed failures via the classificationResultsOutputFiles_url link listed.";

	public File classify(Build build, File rf2DeltaFile) throws BusinessServiceException {
		LOGGER.info("Run classification for product {} and build id {}", build.getProductKey(), build.getId());
		if (!rf2DeltaFile.exists() || !rf2DeltaFile.canRead()) {
			throw new IllegalArgumentException("File doesn't exist " + rf2DeltaFile.getAbsolutePath());
		}
		String previousPublished = build.getConfiguration().getPreviousPublishedPackage();
		File zipTempDir = Files.createTempDir();
		File rf2DeltaZipFile = new File(zipTempDir, "rf2Delta_" + build.getId() + ".zip");
		// Create a Delta package based on the input files and send to classification service
		try {
			ZipFileUtils.zip(rf2DeltaFile.getAbsolutePath(), rf2DeltaZipFile.getAbsolutePath());
			// Classify
			return classificationRestClient.classify(rf2DeltaZipFile, previousPublished, null);
		} catch (IOException e) {
			throw new BusinessServiceException("Failed to zip rf2 delta files for classification", e);
		} finally {
			FileUtils.deleteQuietly(zipTempDir);
		}
	}

	public File downloadInputDelta(final Build build) throws ProcessingException, IOException {
		LOGGER.info("Creating delta archive for classification");
		final File deltaTempDir = Files.createTempDir();
		for (String downloadFilename : buildDAO.listInputFileNames(build)) {
			if (!isRequiredFileForClassification(downloadFilename)) continue;
			LOGGER.info("Prepare {} for archiving", downloadFilename);
			String rename = (REFSET_FILE_PATTERN.matcher(downloadFilename).matches() && !OWL_REFSET_FILE_PATTERN.matcher(downloadFilename).matches()) ? downloadFilename.replace(RF2Constants.INPUT_FILE_PREFIX, RF2Constants.DER2) : downloadFilename.replace(RF2Constants.INPUT_FILE_PREFIX, RF2Constants.SCT2);
			LOGGER.info("Rename {} to {} for archiving", downloadFilename, rename);
			final File localFile = new File(deltaTempDir, rename);

			try (InputStream inputFileStream = buildDAO.getInputFileStream(build, downloadFilename);
			FileOutputStream out = new FileOutputStream(localFile)) {
				if (inputFileStream != null) {
					StreamUtils.copy(inputFileStream, out);
				} else {
					throw new ProcessingException("Didn't find input file:" + downloadFilename);
				}
			}
		}
		return deltaTempDir;
	}

	public File downloadOutputDelta(final Build build) throws ProcessingException, IOException {
		LOGGER.info("Creating delta archive for classification with output files");
		final File deltaTempDir = Files.createTempDir();
		for (String fileName : buildDAO.listOutputFilePaths(build)) {
			if (!isRequiredFileForClassification(fileName)) continue;
			LOGGER.info("Prepare {} for archiving", fileName);
			String rename = fileName.startsWith("x") ? fileName.substring(1) : fileName;
			LOGGER.info("Rename {} to {} for archiving", fileName, rename);
			final File localFile = new File(deltaTempDir, rename);
			try (InputStream inputFileStream = buildDAO.getOutputFileInputStream(build, fileName);
			FileOutputStream out = new FileOutputStream(localFile)) {
				if (inputFileStream != null) {
					StreamUtils.copy(inputFileStream, out);
				} else {
					throw new ProcessingException("Didn't find input file:" + fileName);
				}
			}
		}
		return deltaTempDir;
	}

	public String validateClassificationResults(File classificationResults, Build build) throws IOException, BusinessServiceException {
		// Raise the errors if the results returned from Classification Service are not empty
		StringBuilder errorMessageBuilder = new StringBuilder();
		File classifierResult = new File(Files.createTempDir(), "result");
		if (!classifierResult.exists()) {
			classifierResult.mkdir();
		}
		if (classifierResult.exists() && classifierResult.isDirectory()) {
			ZipFileUtils.extractFilesFromZipToOneFolder(classificationResults, classifierResult.getAbsolutePath());
		} else {
			throw new BusinessServiceException("Failed to create folder to extract classification results:" + classifierResult.getAbsolutePath());
		}

		File [] resultFiles = classifierResult.listFiles();
		if (resultFiles == null ) {
			throw new BusinessServiceException("No files found in the extracted classification result folder:"
					+ classifierResult.getAbsolutePath());
		}
		for (File file : resultFiles) {
			if (file.getName().endsWith(RF2Constants.TXT_FILE_EXTENSION)) {
				if (file.getName().startsWith(RF2Constants.RELASHIONSHIP_DELTA_PREFIX)) {
					List<String> results = FileUtils.readLines(file, Charset.defaultCharset());
					if (results.size() > 1) {
						String errorMessage = String.format(ERROR_MSG_FORMAT, "relationship", (results.size() - 1));
						LOGGER.error(errorMessage);
						buildDAO.putClassificationResultOutputFile(build, file);
						errorMessageBuilder.append(errorMessage);
					}
				} else if(file.getName().startsWith(EQUIVALENT_CONCEPT_REFSET)) {
					List<String> results = FileUtils.readLines(file, Charset.defaultCharset());
					if (results.size() > 1) {
						String errorMessage = String.format(ERROR_MSG_FORMAT, "equivalent concept refsets", (results.size() - 1));
						LOGGER.error(errorMessage);
						buildDAO.putClassificationResultOutputFile(build, file);
						errorMessageBuilder.append(errorMessage);
					}
				}

			}
		}
		return errorMessageBuilder.toString();
	}

	private boolean isRequiredFileForClassification(String filename) {
		return Stream.of(CONCEPT_PATTERN, STATED_RELATIONSHIP_PATTERN, RELATIONSHIP_PATTERN, MRCM_ATTRIBUTE_DOMAIN_DELTA_PATTERN,
				OWL_REFSET_FILE_PATTERN, MODULE_DEPENDENCY_FILE_PATTERN).anyMatch(pattern -> pattern.matcher(filename).matches());
	}

}
