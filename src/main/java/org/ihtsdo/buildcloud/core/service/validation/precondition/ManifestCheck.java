package org.ihtsdo.buildcloud.core.service.validation.precondition;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;

import jakarta.xml.bind.JAXBException;

import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.manifest.FolderType;
import org.ihtsdo.buildcloud.core.manifest.ListingType;
import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.buildcloud.core.service.helper.ManifestXmlFileParser;
import org.ihtsdo.buildcloud.core.service.validation.ReleaseNamingValidator;
import org.ihtsdo.otf.naming.NamingConvention;
import org.ihtsdo.otf.rest.exception.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;
import org.springframework.stereotype.Service;

@Service
public class ManifestCheck extends PreconditionCheck {

	private static final String COMMA = ",";
	private static final String HYPHEN = "_";
	private static final String RELEASE_DATE_NOT_MATCHED_MSG = "The following file names specified in the manifest:%s don't have "
			+ "the same release date as configured in the product:%s.";
	private static final String PRESENT_IN_SNAPSHOT_BUT_NOT_IN_FULL_MSG = "The following file names specified in the Snapshot folder but not found in the Full folder: %s";
	private static final String PRESENT_IN_FULL_BUT_NOT_IN_SNAPSHOT_MSG = "The following file names specified in the Full folder but not found in the Snapshot folder: %s";
	private static final String INVALID_RELEASE_PACKAGE_NAME_MSG = "The package name does not follow the packaging conventions: %s";
	private static final String INVALID_FILE_NAME_AGAINST_BETA_RELEASE_MSG = "The following files which specified in the manifest are required starting with x for a Beta release: %s";
	private static final String INVALID_RELEASE_FILE_FORMAT_MSG = "The following file names specified in the manifest:%s don't follow naming convention:%s.";

	private static final String DER1 = "der1";
	private static final String SCT1 = "sct1";
	private static final String EMPTY_FILE_NAME_MSG = "Total number of files with no file name specified: %d";
	private static final String README_FILE_NOT_FOUND_MSG = "No Readme file ends with .txt found in manifest.";
	private static final String INVALID_FILES_IN_FOLDER = "Invalid files in %s folder: %s.";
	private static final Logger LOGGER = LoggerFactory.getLogger(ManifestCheck.class);

	private final BuildDAO buildDAO;

	private final ReleaseNamingValidator releaseNamingValidator;

	public ManifestCheck(BuildDAO buildDAO, ReleaseNamingValidator releaseNamingValidator) {
		this.buildDAO = buildDAO;
		this.releaseNamingValidator = releaseNamingValidator;
	}

	@Override
	public void runCheck(final Build build) {
		try (InputStream manifestInputSteam = buildDAO.getManifestStream(build)) {
			//check that a manifest file is present.
			//check that the manifest conforms to the XSD and specifically, that we can find a valid root folder
			final ManifestXmlFileParser parser = new ManifestXmlFileParser();
			final ListingType manifestListing = parser.parse(manifestInputSteam);
			final String releaseVersion = build.getConfiguration().getEffectiveTimeSnomedFormat();
			if (releaseVersion != null) {
				final NamingConvention namingConvention = releaseNamingValidator.getNamingConvention(build);
				final String invalidFileNamesInFolderMsg = validateFileNamesAgainstFolder(manifestListing);
				if (StringUtils.hasLength(invalidFileNamesInFolderMsg)) {
					fatalError(invalidFileNamesInFolderMsg);
					return;
				}

				if (build.getConfiguration().isBetaRelease()) {
					final String invalidFileNamesAgainstBetaReleaseMsg = validateFileNamesAgainstBetaRelease(manifestListing);
					if (StringUtils.hasLength(invalidFileNamesAgainstBetaReleaseMsg)) {
						fatalError(invalidFileNamesAgainstBetaReleaseMsg);
						return;
					}
				}

				final String invalidFileFormatMsg = validateFileFormat(manifestListing, namingConvention);
				if (StringUtils.hasLength(invalidFileFormatMsg)) {
					fail(invalidFileFormatMsg);
					return;
				}

				final String invalidFilePresentMsg = validateManifestStructure(manifestListing);
				if (StringUtils.hasLength(invalidFilePresentMsg)) {
					fail(invalidFilePresentMsg);
					return;
				}

				final String invalidReleaseVersionMsg = validateReleaseDate(manifestListing, releaseVersion);
				final boolean validReleasePackageName = releaseNamingValidator.isValidPackageName(manifestListing.getFolder().getName(), namingConvention);
				if (StringUtils.hasLength(invalidReleaseVersionMsg) || !validReleasePackageName) {
					String warningMsg = "";
					if (StringUtils.hasLength(invalidReleaseVersionMsg)) {
						warningMsg = invalidReleaseVersionMsg;
					}
					if (!validReleasePackageName) {
						String invalidPackageNameMsg = getInvalidPackageNameMessage(manifestListing.getFolder().getName(), namingConvention);
						warningMsg = StringUtils.hasLength(invalidReleaseVersionMsg) ?
								warningMsg + " " + invalidPackageNameMsg : invalidPackageNameMsg;
					}
					warning(warningMsg);
					return;
				}
			}
			pass();
		} catch (ResourceNotFoundException | JAXBException | IOException e) {
			LOGGER.error(String.format("Exception thrown when validating manifest file for build %s", build.getId()), e);
			fatalError("Build manifest is missing or invalid: " + e.getMessage());
		}
	}

	/**
	 * The expected package name convention, followed in the current naming convention by why the name breaks it, e.g.
	 * that the ManagedService product option or the RF1/RF2 format element is no longer allowed.
	 */
	private String getInvalidPackageNameMessage(final String packageName, final NamingConvention namingConvention) {
		final StringBuilder message = new StringBuilder(String.format(INVALID_RELEASE_PACKAGE_NAME_MSG, releaseNamingValidator.getPackageNameConvention(namingConvention)));
		releaseNamingValidator.getPackageNameRuleViolations(packageName, namingConvention)
				.forEach(violation -> message.append(" ").append(violation));
		return message.toString();
	}

	private String validateManifestStructure(final ListingType manifestListing) {
		List<FolderType> folderTypes = manifestListing.getFolder().getFolder();
		List<String> snapshotFiles = new ArrayList<>();
		List<String> fullFiles = new ArrayList<>();
		for (FolderType folderType : folderTypes) {
			String folderName = folderType.getName();
			if (RF2Constants.SNAPSHOT.equals(folderName)) {
				snapshotFiles = ManifestFileListingHelper.getFilesByFolderName(manifestListing, folderName);
			} else if (RF2Constants.FULL.equals(folderName)) {
				fullFiles = ManifestFileListingHelper.getFilesByFolderName(manifestListing, folderName);
			}
		}
		if (!snapshotFiles.isEmpty() && !fullFiles.isEmpty()) {
			List <String> finalFullFiles = fullFiles;
			List <String> finalSnapshotFiles = snapshotFiles;
			List<String> missingFilesInFullFolder = snapshotFiles.stream()
					.filter(file -> !finalFullFiles.contains(file.replace("Snapshot_", "Full_").replace("Snapshot-", "Full-")))
					.collect(Collectors.toList());
			List<String> missingFilesInSnapshotFolder = fullFiles.stream()
					.filter(file -> !finalSnapshotFiles.contains(file.replace("Full_", "Snapshot_").replace("Full-", "Snapshot-")))
					.collect(Collectors.toList());
			if (!missingFilesInFullFolder.isEmpty()) {
				return String.format(PRESENT_IN_SNAPSHOT_BUT_NOT_IN_FULL_MSG, String.join(", ", missingFilesInFullFolder));
			}
			if (!missingFilesInSnapshotFolder.isEmpty()) {
				return String.format(PRESENT_IN_FULL_BUT_NOT_IN_SNAPSHOT_MSG, String.join(", ", missingFilesInSnapshotFolder));
			}
		}
		return null;
	}

	private String validateFileNamesAgainstBetaRelease(ListingType manifestListing) {
		final StringBuilder invalidFileNameMsgBuilder = new StringBuilder();
		final String zipFileName = manifestListing.getFolder().getName();

		// check package name
		if (StringUtils.hasLength(zipFileName) && !zipFileName.startsWith(RF2Constants.BETA_RELEASE_PREFIX)) {
			invalidFileNameMsgBuilder.append(zipFileName);
		}
		//check that sct2 and der2 file names starting with X
		final List<String> fileNames = ManifestFileListingHelper.listAllFiles(manifestListing);
		for (final String fileName : fileNames) {
			if (!fileName.startsWith(RF2Constants.README_FILENAME_PREFIX)
				&& !fileName.startsWith(RF2Constants.RELEASE_INFORMATION_FILENAME_PREFIX)
				&& !fileName.startsWith(RF2Constants.BETA_RELEASE_PREFIX)) {
				if (!invalidFileNameMsgBuilder.isEmpty()) {
					invalidFileNameMsgBuilder.append(COMMA);
				}
				invalidFileNameMsgBuilder.append(fileName);
			}
		}
		if (!invalidFileNameMsgBuilder.isEmpty()) {
			return String.format(INVALID_FILE_NAME_AGAINST_BETA_RELEASE_MSG, invalidFileNameMsgBuilder);
		}
		return "";
	}

	private String validateFileFormat(final ListingType manifestListing, final NamingConvention namingConvention) {
		final List<String> invalidFileNames = new ArrayList<>();
		final List<String> ruleViolations = new ArrayList<>();
		boolean isReadmeFound = false;
		int emptyFileNameCount = 0;
		for (final String fileName : ManifestFileListingHelper.listAllFiles(manifestListing)) {
			if (fileName == null || fileName.trim().isEmpty()) {
				emptyFileNameCount++;
			} else if (!isReadmeFound && isReadmeFile(fileName)) {
				isReadmeFound = true;
			} else if (!isValidFileFormat(fileName, namingConvention)) {
				invalidFileNames.add(fileName);
				ruleViolations.addAll(releaseNamingValidator.getFileNameRuleViolations(fileName, namingConvention));
			}
		}

		final StringBuilder result = new StringBuilder();
		if (!invalidFileNames.isEmpty()) {
			result.append(String.format(INVALID_RELEASE_FILE_FORMAT_MSG, String.join(COMMA, invalidFileNames), releaseNamingValidator.getFileNameConvention(namingConvention)));
			ruleViolations.forEach(violation -> result.append(" ").append(violation));
		}
		if (!isReadmeFound) {
			result.append(README_FILE_NOT_FOUND_MSG);
		}
		if (emptyFileNameCount > 0) {
			result.append(String.format(EMPTY_FILE_NAME_MSG, emptyFileNameCount));
		}
		return result.isEmpty() ? null : result.toString();
	}

	private static boolean isReadmeFile(final String fileName) {
		return fileName.startsWith(RF2Constants.README_FILENAME_PREFIX) && fileName.endsWith(RF2Constants.README_FILENAME_EXTENSION);
	}

	/**
	 * RF2 file names must follow the naming convention and RF1 file names must have five elements. Other files, such as
	 * the release information file, are not checked.
	 */
	private boolean isValidFileFormat(final String fileName, final NamingConvention namingConvention) {
		if (fileName.startsWith(RF2Constants.SCT2) || fileName.startsWith(RF2Constants.DER2)) {
			return releaseNamingValidator.isValidFileName(fileName, namingConvention);
		}
		if (fileName.startsWith(SCT1) || fileName.startsWith(DER1)) {
			return fileName.split(RF2Constants.FILE_NAME_SEPARATOR).length == 5;
		}
		return true;
	}

	private String validateReleaseDate(final ListingType manifestListing, final String releaseVersion) {
		final StringBuilder releaseVersionMsgBuilder = new StringBuilder();

		final String zipFileName = manifestListing.getFolder().getName();
		if (!zipFileName.contains(releaseVersion)) {
			releaseVersionMsgBuilder.append(zipFileName);
		}
		//check that sct2 and der2 file names have got the same date as the release date/version
		final List<String> fileNames = ManifestFileListingHelper.listAllFiles(manifestListing);
		for (final String fileName : fileNames) {
			//check file name is not empty
			if (fileName == null || fileName.trim().isEmpty()) {
				continue;
			}
			if (fileName.startsWith(RF2Constants.README_FILENAME_PREFIX) && fileName.endsWith(RF2Constants.README_FILENAME_EXTENSION)) {
				if (fileName.split(RF2Constants.FILE_NAME_SEPARATOR).length >= 2) {
					if (!fileName.contains(releaseVersion)) {
						if (!releaseVersionMsgBuilder.isEmpty()) {
							releaseVersionMsgBuilder.append(COMMA);
						}
						releaseVersionMsgBuilder.append(fileName);
					}
				}
				continue;
			}
			// check RF1 and RF2 file name convention
			if (fileName.startsWith(RF2Constants.SCT2) || fileName.startsWith(RF2Constants.DER2) || fileName.startsWith(SCT1) || fileName.startsWith(DER1)) {
				final String[] tokens = fileName.split(RF2Constants.FILE_NAME_SEPARATOR);
				if (!tokens[tokens.length - 1].contains(releaseVersion)) {
					if (!releaseVersionMsgBuilder.isEmpty()) {
						releaseVersionMsgBuilder.append(COMMA);
					}
					releaseVersionMsgBuilder.append(fileName);
				}
            }
		}


		final StringBuilder result = new StringBuilder();
		if (!releaseVersionMsgBuilder.isEmpty()) {
			result.append(String.format(RELEASE_DATE_NOT_MATCHED_MSG, releaseVersionMsgBuilder, releaseVersion));
		}
		if (!result.isEmpty()) {
			return result.toString();
		}
		return null;
	}

	private String validateFileNamesAgainstFolder(final ListingType manifestListing) {
		List<FolderType> folderTypes = manifestListing.getFolder().getFolder();
		final StringBuilder result = new StringBuilder();
		for (FolderType folderType : folderTypes) {
			String folderName = folderType.getName();
			List<String> fileNames = ManifestFileListingHelper.getFilesByFolderName(manifestListing, folderName);
			List<String> invalidFileNames;
			if (RF2Constants.DELTA.equals(folderName)) {
				invalidFileNames = getFileNamesContainsAny(fileNames, RF2Constants.SNAPSHOT + HYPHEN, RF2Constants.FULL + HYPHEN);
				if (!invalidFileNames.isEmpty()) {
					result.append(String.format(INVALID_FILES_IN_FOLDER, RF2Constants.DELTA, String.join(COMMA, invalidFileNames)));
				}
			} else if (RF2Constants.SNAPSHOT.equals(folderName)) {
				invalidFileNames = getFileNamesContainsAny(fileNames, RF2Constants.DELTA + HYPHEN, RF2Constants.FULL + HYPHEN);
				if (!invalidFileNames.isEmpty()) {
					result.append(String.format(INVALID_FILES_IN_FOLDER, RF2Constants.SNAPSHOT, String.join(COMMA, invalidFileNames)));
				}
			} else if (RF2Constants.FULL.equals(folderName)) {
				invalidFileNames =  getFileNamesContainsAny(fileNames, RF2Constants.DELTA + HYPHEN, RF2Constants.SNAPSHOT + HYPHEN);
				if (!invalidFileNames.isEmpty()) {
					result.append(String.format(INVALID_FILES_IN_FOLDER, RF2Constants.FULL, String.join(COMMA, invalidFileNames)));
				}
			}   // do nothing

		}

		return  result.toString();
	}

	private List<String> getFileNamesContainsAny(List<String> fileNames, String... patterns) {
		List<String> result = new ArrayList<>();
		for (String fileName : fileNames) {
			if (Arrays.stream(patterns).parallel().anyMatch(fileName::contains)) {
				result.add(fileName);
			}
		}

		return result;
	}
}
