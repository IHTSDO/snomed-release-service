package org.ihtsdo.buildcloud.core.service.build.database.map;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.otf.rest.exception.BadConfigurationException;
import org.ihtsdo.snomed.util.rf2.schema.Field;
import org.ihtsdo.snomed.util.rf2.schema.TableSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ReferenceSetCompositeKeyPatternFactory {

	private static final Logger LOGGER = LoggerFactory.getLogger(ReferenceSetCompositeKeyPatternFactory.class);
	private static final String ASSOCIATION = "Association";
	private static final String REFSET = "Refset";
	private static final List<String> RELEASE_TYPES = List.of("Full", "Snapshot", "Delta");
	private static final List<String> PACKAGE_TYPE_TAGS = List.of("Edition", "Extension", "Derivative");
	private final Map<String, List<Integer>> customRefsetCompositeKeys;
	
	public ReferenceSetCompositeKeyPatternFactory(final Map<String, List<Integer>> customRefsetCompositeKeyMap) {
		customRefsetCompositeKeys = customRefsetCompositeKeyMap;
	}

	public Pattern getRefsetCompositeKeyPattern(final TableSchema tableSchema, final String refsetId) throws BadConfigurationException {
		final Set<Integer> fieldIndexes = new TreeSet<>();
		final List<Field> fields = tableSchema.getFields();
		fieldIndexes.add(4); // refsetId is a must
		boolean customCompositeKey = false;
		if (customRefsetCompositeKeys.containsKey(refsetId)) {
			customCompositeKey = true;
			fieldIndexes.addAll(customRefsetCompositeKeys.get(refsetId));
		} else {
			final String fileName = tableSchema.getFilename();
			if (fileName.contains(RF2Constants.EXTENEDED_MAP_FILE_IDENTIFIER) || fileName.contains(RF2Constants.COMPLEX_MAP_FILE_IDENTIFIER)) {
				fieldIndexes.add(5);
				fieldIndexes.add(7);
				fieldIndexes.add(10);
			} else if (fileName.contains(RF2Constants.REFERENCE_SET_DESCRIPTOR_FILE_IDENTIFIER)) {
				// Reference Set Descriptor - need the attributeOrder to make the row unique
				fieldIndexes.add(5);
				fieldIndexes.add(8);
			} else if (fileName.contains(RF2Constants.SIMPLE_MAP_FILE_IDENTIFIER) || isAssociationFile(fileName)) {
				fieldIndexes.add(5);
				fieldIndexes.add(6);
			} else if (fileName.contains(RF2Constants.MODULE_DEPENDENCY_FILE_IDENTIFIER)) {
				// Module Dependency
				// id	effectiveTime	active	moduleId	[refsetId	referencedComponentId	sourceEffectiveTime	targetEffectiveTime]
				fieldIndexes.add(5);
				fieldIndexes.add(6);
				fieldIndexes.add(7);
			} else {
				// Simple RefSet or Description type
				fieldIndexes.add(5);
			}
		}

		final int maxFieldIndex = fields.size() - 1;
		final Integer maxConfiguredFieldIndex = Collections.max(fieldIndexes);
		if (maxConfiguredFieldIndex > maxFieldIndex) {
			throw new BadConfigurationException("Reference set composite key index " + maxConfiguredFieldIndex + " is out of bounds for file " + tableSchema.getFilename() + ".");
		}

		final List<String> fieldNames = new ArrayList<>();
		StringBuilder patternString = new StringBuilder();
		boolean alreadyMatchingTab = false;
		for (int a = 0; !fieldIndexes.isEmpty(); a++) {
			if (a > 0) {
				if (alreadyMatchingTab) {
					alreadyMatchingTab = false;
				} else {
					patternString.append("\t");
				}
			}
 			if (!fieldIndexes.contains(a)) {
				patternString.append("[^\t]*");
			} else {
				fieldIndexes.remove(a);
				fieldNames.add(a + " (" + fields.get(a).getName() + ")");
				patternString.append("([^\t]*\t?)");
				alreadyMatchingTab = true;
			}
		}
		patternString.append(".*");

		LOGGER.info("Reference Set {} in {} using {} composite key with fields {}, pattern {}", refsetId, tableSchema.getFilename(), customCompositeKey ? "custom" : "standard", fieldNames, patternString);
		return Pattern.compile(patternString.toString());
	}

	/**
	 * Whether the file holds association refset members, whose rows are only unique with the target component.
	 * Legacy file names call the refset {@code AssociationReference}; the current naming convention calls it
	 * {@code Association}, and the package type tag, when present, follows the content type,
	 * e.g. {@code der2_cRefsetEdition_AssociationSnapshot_INT_20270701.txt}.
	 */
	static boolean isAssociationFile(final String fileName) {
		if (fileName.contains(RF2Constants.ASSOCIATION_REFERENCE_FILE_IDENTIFIER)) {
			return true;
		}
		final String summary = getRefsetContentSubTypeSummary(fileName);
		return summary != null && summary.endsWith(ASSOCIATION);
	}

	/**
	 * @return the refset name part of a refset file's content sub type, without the release type and language code,
	 * e.g. {@code Association} for {@code der2_cRefsetEdition_AssociationSnapshot_INT_20270701.txt};
	 * null if the file is not a refset file
	 */
	private static String getRefsetContentSubTypeSummary(final String fileName) {
		final String[] elements = fileName.substring(fileName.lastIndexOf('/') + 1).split("_");
		if (elements.length < 3 || !removeSuffix(elements[1], PACKAGE_TYPE_TAGS).endsWith(REFSET)) {
			return null;
		}
		String summary = elements[2];
		final int languageCodeStart = summary.indexOf('-');
		if (languageCodeStart >= 0) {
			summary = summary.substring(0, languageCodeStart);
		}
		return removeSuffix(summary, RELEASE_TYPES);
	}

	private static String removeSuffix(final String value, final List<String> suffixes) {
		for (final String suffix : suffixes) {
			if (value.endsWith(suffix)) {
				return value.substring(0, value.length() - suffix.length());
			}
		}
		return value;
	}
}
