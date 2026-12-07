package org.ihtsdo.buildcloud.core.service.build;

import org.ihtsdo.buildcloud.core.service.validation.ReleaseNamingValidator;
import org.ihtsdo.otf.naming.NamingConvention;
import org.ihtsdo.otf.naming.NamingConventions;

import java.text.Normalizer;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the file in a published package, such as the previous release or the dependency release, or among the build's
 * own files, that holds the same content as a given file, whichever naming convention either package follows. Names are compared on
 * their file type, content type and content sub type, ignoring:
 * <ul>
 *     <li>any folder path, the beta prefix and the version date;</li>
 *     <li>the package type tag, e.g. {@code sct2_DescriptionEdition_Delta-en_...} matches
 *     {@code sct2_Description_Delta-en_...};</li>
 *     <li>the renamed refset files, e.g. {@code AssociationReference} matches {@code Association} and
 *     {@code SimpleRefset} matches {@code Simple};</li>
 *     <li>the dialect, e.g. {@code sct2_Description_Delta-en_...} matches {@code sct2_Description_Delta-en-AU_...},
 *     although a file with the same dialect is chosen first when the package holds both;</li>
 *     <li>the language code, when only one of the names has one, as files in the current naming convention carry no
 *     language code, e.g. {@code sct2_DescriptionEdition_Delta_...} matches {@code sct2_Description_Delta-en_...}.
 *     A file without a language code holds every language, so it matches all the files of the other package that
 *     differ only in their language code: see {@link #findAll(Collection)}.</li>
 * </ul>
 * For a previous release the country/namespace element must also be the same, as it is for files of the same product;
 * for a dependency release it is ignored, since the dependency belongs to another product.
 * <p>
 * The name to match may be cut short after the content sub type, e.g. {@code sct2_StatedRelationship_Snapshot}, in
 * which case only the elements it has are compared.
 */
public final class EquivalentReleaseFileMatcher implements Function<Collection<String>, Optional<String>> {

	private static final Pattern BETA_PREFIX = Pattern.compile("^x(?=(sct2|der2|rel2)_)");
	private static final Pattern CONTENT_SUB_TYPE = Pattern.compile("^(?<summary>.*?)(?<releaseType>Full|Snapshot|Delta)(?:-(?<language>[^_]+))?$");
	private static final String SEPARATOR = "_";
	private static final int MIN_ELEMENTS = 3;
	private static final int COUNTRY_NAMESPACE_INDEX = 3;

	private final String fileName;
	private final boolean sameCountryNamespace;
	private final Optional<Key> key;

	private EquivalentReleaseFileMatcher(String fileName, boolean sameCountryNamespace) {
		this.fileName = fileName;
		this.sameCountryNamespace = sameCountryNamespace;
		this.key = Key.of(fileName);
	}

	/**
	 * @param fileName the name, with or without a folder path, of the current build's file
	 * @return a matcher for the same file of the same product in its previous release
	 */
	public static EquivalentReleaseFileMatcher forPreviousRelease(String fileName) {
		return forSameProduct(fileName);
	}

	/**
	 * @param fileName the name, with or without a folder path, of a file of the product, e.g. {@code sct2_Concept_Delta_INT}
	 * @return a matcher for that file among the files of the same product, such as the build's own input or
	 * transformed files or its previous release
	 */
	public static EquivalentReleaseFileMatcher forSameProduct(String fileName) {
		return new EquivalentReleaseFileMatcher(fileName, true);
	}

	/**
	 * @param fileName the name, with or without a folder path, of the current build's file
	 * @return a matcher for the file with the same content in the release that the product depends on
	 */
	public static EquivalentReleaseFileMatcher forDependencyRelease(String fileName) {
		return new EquivalentReleaseFileMatcher(fileName, false);
	}

	/**
	 * @param candidates the names, with or without a folder path, of the files in a package
	 * @return the equivalent file, the first of {@link #findAll(Collection)}, or empty if there is none
	 */
	@Override
	public Optional<String> apply(Collection<String> candidates) {
		return findAll(candidates).stream().findFirst();
	}

	/**
	 * The equivalent files, in the order given: those with the same language and dialect code, or none, if there are
	 * any; else those with the same language code; else, when only one side has a language code, every file that
	 * differs only in it, e.g. both {@code sct2_Description_Delta-en_...} and {@code sct2_Description_Delta-fr_...}
	 * for {@code sct2_DescriptionEdition_Delta_...}, whose content they hold together.
	 *
	 * @param candidates the names, with or without a folder path, of the files in a package
	 * @return the equivalent files, or an empty list if there is none
	 */
	public List<String> findAll(Collection<String> candidates) {
		if (key.isEmpty()) {
			return List.of();
		}
		Key target = key.get();
		for (LanguageMatch languageMatch : LanguageMatch.values()) {
			List<String> matches = candidates.stream()
					.filter(candidate -> Key.of(candidate).filter(k -> target.matches(k, sameCountryNamespace, languageMatch)).isPresent())
					.toList();
			if (!matches.isEmpty()) {
				return matches;
			}
		}
		return List.of();
	}

	/** How closely the language codes of two names must agree, from the closest to the loosest. */
	private enum LanguageMatch {
		/** The same language and dialect code, or neither name has one. */
		SAME_DIALECT,
		/** The same language code, whatever the dialect. */
		SAME_LANGUAGE,
		/** Only one of the names has a language code. */
		ONE_WITHOUT_LANGUAGE
	}

	@Override
	public String toString() {
		return "equivalent to " + fileName;
	}

	/**
	 * @param fileType     e.g. {@code sct2}
	 * @param contentType  without any package type tag, e.g. {@code Description}
	 * @param summary      the content sub type before the release type, in the current convention's terms
	 * @param releaseType  {@code Full}, {@code Snapshot} or {@code Delta}
	 * @param language     the language code without any dialect, lower case, or null
	 * @param dialect      the language or dialect code as given, lower case, or null
	 * @param countryNamespace the country/namespace element, or null if the name is cut short before it
	 */
	private record Key(String fileType, String contentType, String summary, String releaseType, String language,
					   String dialect, String countryNamespace) {

		static Optional<Key> of(String fileName) {
			if (fileName == null) {
				return Optional.empty();
			}
			String name = Normalizer.normalize(fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1), Normalizer.Form.NFC);
			name = BETA_PREFIX.matcher(name).replaceFirst("");
			String[] elements = name.split(SEPARATOR);
			if (elements.length < MIN_ELEMENTS) {
				return Optional.empty();
			}
			Matcher contentSubType = CONTENT_SUB_TYPE.matcher(elements[2]);
			Optional<String> contentType = ReleaseNamingValidator.getContentType(name);
			if (!contentSubType.matches() || contentType.isEmpty()) {
				return Optional.empty();
			}
			String dialect = contentSubType.group("language") != null ? contentSubType.group("language").toLowerCase(Locale.ROOT) : null;
			return Optional.of(new Key(elements[0], contentType.get(),
					NamingConventions.convertContentSubTypeSummary(contentSubType.group("summary"), NamingConvention.CURRENT),
					contentSubType.group("releaseType"), toLanguageCode(dialect), dialect,
					elements.length > COUNTRY_NAMESPACE_INDEX ? elements[COUNTRY_NAMESPACE_INDEX] : null));
		}

		boolean matches(Key other, boolean sameCountryNamespace, LanguageMatch languageMatch) {
			return fileType.equals(other.fileType) && contentType.equals(other.contentType) && summary.equals(other.summary)
					&& releaseType.equals(other.releaseType) && languagesMatch(other, languageMatch)
					&& (!sameCountryNamespace || countryNamespace == null || other.countryNamespace == null
					|| countryNamespace.equalsIgnoreCase(other.countryNamespace));
		}

		private boolean languagesMatch(Key other, LanguageMatch languageMatch) {
			return switch (languageMatch) {
				case SAME_DIALECT -> Objects.equals(dialect, other.dialect);
				case SAME_LANGUAGE -> language != null && language.equals(other.language);
				case ONE_WITHOUT_LANGUAGE -> (language == null) != (other.language == null);
			};
		}

		private static String toLanguageCode(String languageOrDialect) {
			if (languageOrDialect == null) {
				return null;
			}
			int hyphen = languageOrDialect.indexOf('-');
			return hyphen >= 0 ? languageOrDialect.substring(0, hyphen) : languageOrDialect;
		}
	}
}
