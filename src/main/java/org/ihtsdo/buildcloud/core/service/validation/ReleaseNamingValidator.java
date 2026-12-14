package org.ihtsdo.buildcloud.core.service.validation;

import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.entity.BuildConfiguration;
import org.ihtsdo.buildcloud.core.service.CodeSystemNamingService;
import org.ihtsdo.otf.naming.NamingConvention;
import org.ihtsdo.otf.naming.NamingConventions;
import org.ihtsdo.otf.naming.PackageType;
import org.ihtsdo.otf.naming.ReleaseFileName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Checks release package and RF2 file names against the naming convention of the build branch's code system. When the
 * convention can not be worked out, for example because the build has no branch or the terminology server can not be
 * reached, a name is accepted if it follows either convention, and messages describe the legacy convention.
 */
@Component
public class ReleaseNamingValidator {

	/** Content types whose files carry a language code but no dialect code in the current naming convention. */
	private static final Set<String> NO_DIALECT_CODE_CONTENT_TYPES = Set.of("Description", "TextDefinition");

	private static final String DIALECT_SEPARATOR = "-";

	private static final String REFSET_CONTENT_TYPE = "Refset";

	private static final String LANGUAGE_REFSET_SUMMARY = "Language";

	private static final Logger LOGGER = LoggerFactory.getLogger(ReleaseNamingValidator.class);

	private final NamingConventions namingConventions;

	private final CodeSystemNamingService codeSystemNamingService;

	/** Human readable descriptions of the configured package name patterns, for use in messages. */
	private final Map<NamingConvention, String> packageNameConventions = new EnumMap<>(NamingConvention.class);

	/** Human readable descriptions of the configured RF2 file name patterns, for use in messages. */
	private final Map<NamingConvention, String> fileNameConventions = new EnumMap<>(NamingConvention.class);

	public ReleaseNamingValidator(NamingConventions namingConventions, CodeSystemNamingService codeSystemNamingService) {
		this.namingConventions = namingConventions;
		this.codeSystemNamingService = codeSystemNamingService;
		for (NamingConvention convention : NamingConvention.values()) {
			packageNameConventions.put(convention,
					NamingPatternDescriber.describe(namingConventions.getPackagePattern(convention).pattern(), NamingPatternDescriber.PACKAGE));
			fileNameConventions.put(convention,
					NamingPatternDescriber.describe(namingConventions.getFilePattern(convention).pattern(), NamingPatternDescriber.FILE));
		}
	}

	/**
	 * The naming convention of the code system that the build branch, or the product's default branch, belongs to.
	 *
	 * @return the convention, or null when the build has no branch, no code system holds the branch or the code systems
	 * can not be loaded
	 */
	public NamingConvention getNamingConvention(Build build) {
		BuildConfiguration configuration = build.getConfiguration();
		if (configuration == null) {
			return null;
		}
		String branchPath = StringUtils.hasLength(configuration.getBranchPath()) ? configuration.getBranchPath() : configuration.getDefaultBranchPath();
		if (!StringUtils.hasText(branchPath)) {
			return null;
		}
		try {
			return codeSystemNamingService.getNamingConvention(branchPath).orElse(null);
		} catch (RuntimeException e) {
			LOGGER.warn("Unable to work out the naming convention for branch {}; names following either convention are accepted.", branchPath, e);
			return null;
		}
	}

	/**
	 * @param convention the convention to check against, or null to accept either convention
	 * @return whether the package name follows the convention
	 */
	public boolean isValidPackageName(String packageName, NamingConvention convention) {
		return conventions(convention).anyMatch(c -> namingConventions.validatePackageName(packageName, c).isEmpty());
	}

	/**
	 * The reasons a package name breaks a rule of the current naming convention, beyond not matching its pattern: the
	 * {@code ManagedService} product option and the RF1/RF2 format element are not allowed, e.g.
	 * {@code SnomedCT_ManagedServiceBE_PRODUCTION_20270315T120000Z} and {@code SnomedCT_InternationalRF2_PRODUCTION_20270131T120000Z}.
	 * Empty when the name is valid, does not match the current pattern at all, or the convention is legacy or not known.
	 */
	public List<String> getPackageNameRuleViolations(String packageName, NamingConvention convention) {
		if (convention != NamingConvention.CURRENT || namingConventions.parsePackageName(packageName, convention).isEmpty()) {
			return List.of();
		}
		return namingConventions.validatePackageName(packageName, convention);
	}

	/**
	 * @param convention the convention to check against, or null to accept either convention
	 * @return whether the RF2 file name follows the convention
	 */
	public boolean isValidFileName(String fileName, NamingConvention convention) {
		return conventions(convention).anyMatch(c -> validateFileName(fileName, c).isEmpty());
	}

	/**
	 * The reasons a file name breaks a rule of a known convention, beyond not matching its pattern, e.g. using
	 * {@code AssociationReference} instead of {@code Association}, or a Description file without a language code or with
	 * a dialect code in the current convention. Empty when the name is valid, does not match the pattern at all or the convention is not known.
	 */
	public List<String> getFileNameRuleViolations(String fileName, NamingConvention convention) {
		if (convention == null || namingConventions.parseFileName(fileName, convention).isEmpty()) {
			return List.of();
		}
		return validateFileName(fileName, convention);
	}

	private List<String> validateFileName(String fileName, NamingConvention convention) {
		List<String> violations = new ArrayList<>(namingConventions.validateFileName(fileName, convention));
		namingConventions.parseFileName(fileName, convention)
				.flatMap(parsed -> getLanguageCodeViolation(parsed, convention))
				.ifPresent(violations::add);
		return violations;
	}

	/**
	 * In the current naming convention a Description or TextDefinition file carries a language code but no dialect code,
	 * e.g. {@code sct2_DescriptionEdition_Snapshot-de_INT_20270131.txt}, not {@code sct2_DescriptionEdition_Snapshot_INT_20270131.txt}
	 * or {@code sct2_DescriptionEdition_Snapshot-de-ch_INT_20270131.txt}, while Language refset files keep their language
	 * or dialect code, e.g. {@code der2_cRefsetEdition_LanguageSnapshot-en_INT_20270131.txt}. The legacy convention has
	 * no such rule.
	 */
	static Optional<String> getLanguageCodeViolation(ReleaseFileName fileName, NamingConvention convention) {
		if (convention != NamingConvention.CURRENT) {
			return Optional.empty();
		}
		String languageCode = fileName.languageCode();
		if (NO_DIALECT_CODE_CONTENT_TYPES.contains(fileName.contentType())) {
			if (languageCode == null) {
				return Optional.of(String.format("File name '%s': %s files carry a language code in the %s naming convention, e.g. %s%s-en",
						fileName.name(), fileName.contentType(), convention, fileName.summary(), fileName.releaseType()));
			}
			if (languageCode.contains(DIALECT_SEPARATOR)) {
				String language = languageCode.substring(0, languageCode.indexOf(DIALECT_SEPARATOR));
				return Optional.of(String.format("File name '%s': %s files carry a language code but no dialect code in the %s naming convention; use '-%s' instead of '-%s'",
						fileName.name(), fileName.contentType(), convention, language, languageCode));
			}
		}
		if (isLanguageRefset(fileName) && fileName.languageCode() == null) {
			return Optional.of(String.format("File name '%s': Language refset files keep their language code in the %s naming convention, e.g. %s%s-en",
					fileName.name(), convention, fileName.summary(), fileName.releaseType()));
		}
		return Optional.empty();
	}

	private static boolean isLanguageRefset(ReleaseFileName fileName) {
		return fileName.contentType() != null && fileName.contentType().endsWith(REFSET_CONTENT_TYPE)
				&& fileName.summary() != null && fileName.summary().endsWith(LANGUAGE_REFSET_SUMMARY);
	}

	/**
	 * A human readable description of the configured package name pattern of the convention.
	 *
	 * @param convention the convention, or null when it is not known, in which case the legacy description is used
	 */
	public String getPackageNameConvention(NamingConvention convention) {
		return packageNameConventions.get(convention == null ? NamingConvention.LEGACY : convention);
	}

	/**
	 * A human readable description of the configured RF2 file name pattern of the convention.
	 *
	 * @param convention the convention, or null when it is not known, in which case the legacy description is used
	 */
	public String getFileNameConvention(NamingConvention convention) {
		return fileNameConventions.get(convention == null ? NamingConvention.LEGACY : convention);
	}

	/**
	 * The content type of an RF2 file name without any package type tag, e.g. {@code Relationship} for both
	 * {@code sct2_Relationship_Delta_INT_20270131.txt} and {@code sct2_RelationshipEdition_Delta_INT_20270131.txt}.
	 *
	 * @return the content type, or empty if the name has no content type element
	 */
	public static Optional<String> getContentType(String fileName) {
		if (fileName == null) {
			return Optional.empty();
		}
		String name = fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1);
		String[] elements = name.split("_");
		if (elements.length < 3) {
			return Optional.empty();
		}
		String contentType = elements[1];
		for (PackageType type : PackageType.values()) {
			if (contentType.length() > type.getTag().length() && contentType.endsWith(type.getTag())) {
				return Optional.of(contentType.substring(0, contentType.length() - type.getTag().length()));
			}
		}
		return Optional.of(contentType);
	}

	private static Stream<NamingConvention> conventions(NamingConvention convention) {
		return convention != null ? Stream.of(convention) : Stream.of(NamingConvention.values());
	}
}
