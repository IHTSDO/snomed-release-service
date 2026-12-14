package org.ihtsdo.buildcloud.core.service.build;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EquivalentReleaseFileMatcherTest {

	@ParameterizedTest(name = "{0} -> {1}: {2}")
	@CsvSource(delimiter = '|', textBlock = """
			sct2_Concept_Delta_AU1000036_20270131.txt                         | sct2_Concept_Delta_INT_20270101.txt                              | true
			sct2_ConceptExtension_Delta_AU1000036_20270131.txt                | sct2_ConceptEdition_Delta_INT_20270101.txt                       | true
			sct2_ConceptExtension_Delta_AU1000036_20270131.txt                | sct2_Concept_Delta_INT_20270101.txt                              | true
			sct2_Concept_Delta_AU1000036_20270131.txt                         | sct2_ConceptEdition_Delta_INT_20270101.txt                       | true
			xsct2_ConceptExtension_Full_AU1000036_20270131.txt                | SnomedCT_International_PRODUCTION_20270101T120000Z/Full/Terminology/sct2_ConceptEdition_Full_INT_20270101.txt | true
			sct2_Description_Delta-en-au_AU1000036_20270131.txt               | sct2_Description_Delta-en_INT_20270101.txt                       | true
			sct2_DescriptionExtension_Delta-en_AU1000036_20270131.txt         | sct2_DescriptionEdition_Delta-en_INT_20270101.txt                | true
			sct2_TextDefinition_Full-en-AU_AU1000036_20270131.txt             | sct2_TextDefinitionEdition_Full-en_INT_20270101.txt              | true
			der2_cRefset_LanguageDelta-en-au_AU1000036_20270131.txt           | der2_cRefsetEdition_LanguageDelta-en_INT_20270101.txt            | true
			der2_cRefset_AssociationReferenceDelta_AU1000036_20270131.txt     | der2_cRefsetEdition_AssociationDelta_INT_20270101.txt            | true
			der2_cRefsetExtension_AssociationDelta_AU1000036_20270131.txt     | der2_cRefset_AssociationReferenceDelta_INT_20250101.txt          | true
			der2_RefsetExtension_SimpleDelta_AU1000036_20270131.txt           | der2_Refset_SimpleRefsetDelta_INT_20250101.txt                   | true
			sct2_Description_Delta-en_AU1000036_20270131.txt                  | sct2_Description_Delta-fr_INT_20270101.txt                       | false
			sct2_Description_Delta-en_AU1000036_20270131.txt                  | sct2_TextDefinition_Delta-en_INT_20270101.txt                    | false
			sct2_Description_Delta-en_AU1000036_20270131.txt                  | sct2_Description_Full-en_INT_20270101.txt                        | false
			sct2_Relationship_Delta_AU1000036_20270131.txt                    | sct2_StatedRelationship_Delta_INT_20270101.txt                   | false
			sct2_Relationship_Delta_AU1000036_20270131.txt                    | sct2_RelationshipConcreteValuesEdition_Delta_INT_20270101.txt    | false
			der2_cRefset_AssociationDelta_AU1000036_20270131.txt              | der2_ccRefset_ExtendedAssociationDelta_INT_20270101.txt          | false
			der2_Refset_123SimpleDelta_AU1000036_20270131.txt                 | der2_Refset_456SimpleDelta_INT_20270101.txt                      | false
			sct2_Concept_Delta_AU1000036_20270131.txt                         | der2_Concept_Delta_INT_20270101.txt                              | false
			sct2_Concept_Delta_AU1000036_20270131.txt                         | Readme_en_20270101.txt                                           | false
			""")
	void findsEquivalentFileInDependencyRelease(String extensionFile, String dependencyFile, boolean expected) {
		assertEquals(expected ? Optional.of(dependencyFile) : Optional.empty(),
				EquivalentReleaseFileMatcher.forDependencyRelease(extensionFile).apply(List.of(dependencyFile)));
	}

	@ParameterizedTest(name = "{0} -> {1}: {2}")
	@CsvSource(delimiter = '|', textBlock = """
			sct2_ConceptEdition_Snapshot_AU1000036_20270531.txt               | sct2_Concept_Snapshot_AU1000036_20270131.txt                     | true
			sct2_Concept_Full_AU1000036_20270531.txt                          | sct2_ConceptEdition_Full_AU1000036_20270131.txt                  | true
			sct2_DescriptionEdition_Snapshot-en_AU1000036_20270531.txt        | sct2_Description_Snapshot-en-AU_AU1000036_20270131.txt           | true
			der2_cRefsetEdition_AssociationFull_AU1000036_20270531.txt        | xder2_cRefset_AssociationReferenceFull_AU1000036_20270131.txt    | true
			der2_RefsetEdition_SimpleSnapshot_AU1000036_20270531.txt          | der2_Refset_SimpleRefsetSnapshot_AU1000036_20270131.txt          | true
			sct2_StatedRelationship_Snapshot                                  | sct2_StatedRelationshipEdition_Snapshot_INT_20270101.txt         | true
			sct2_ConceptEdition_Snapshot_AU1000036_20270531.txt               | sct2_Concept_Snapshot_INT_20270101.txt                           | false
			sct2_ConceptEdition_Snapshot_AU1000036_20270531.txt               | sct2_Concept_Full_AU1000036_20270131.txt                         | false
			""")
	void findsEquivalentFileInPreviousRelease(String currentFile, String previousFile, boolean expected) {
		assertEquals(expected ? Optional.of(previousFile) : Optional.empty(),
				EquivalentReleaseFileMatcher.forPreviousRelease(currentFile).apply(List.of(previousFile)));
	}

	@Test
	void fileWithLanguageCodeMatchesEveryDialectFileOfThatLanguage() {
		List<String> previousFiles = List.of(
				"sct2_Description_Snapshot-de-ch_CH1000195_20270315.txt",
				"sct2_Description_Snapshot-de-li_CH1000195_20270315.txt",
				"sct2_Description_Snapshot-fr_CH1000195_20270315.txt",
				"sct2_TextDefinition_Snapshot-de-ch_CH1000195_20270315.txt");
		assertEquals(List.of("sct2_Description_Snapshot-de-ch_CH1000195_20270315.txt", "sct2_Description_Snapshot-de-li_CH1000195_20270315.txt"),
				EquivalentReleaseFileMatcher.forPreviousRelease("sct2_DescriptionExtension_Snapshot-de_CH1000195_20270915.txt").findAll(previousFiles));
		assertEquals(List.of("sct2_Description_Snapshot-fr_CH1000195_20270315.txt"),
				EquivalentReleaseFileMatcher.forPreviousRelease("sct2_DescriptionExtension_Snapshot-fr_CH1000195_20270915.txt").findAll(previousFiles));
	}

	@Test
	void fileWithoutLanguageCodeMatchesNoLanguageFile() {
		List<String> previousFiles = List.of(
				"sct2_Description_Snapshot-nl_BE1000172_20270315.txt",
				"sct2_Description_Snapshot-fr_BE1000172_20270315.txt");
		assertEquals(List.of(),
				EquivalentReleaseFileMatcher.forPreviousRelease("sct2_DescriptionEdition_Snapshot_BE1000172_20270915.txt").findAll(previousFiles));
		assertEquals(Optional.empty(),
				EquivalentReleaseFileMatcher.forDependencyRelease("der2_cRefset_LanguageFull-en_AU1000036_20270131.txt")
						.apply(List.of("der2_cRefsetEdition_LanguageFull_INT_20270101.txt")));
	}

	@Test
	void prefersFileWithSameDialect() {
		List<String> previousFiles = List.of(
				"sct2_Description_Snapshot-en-GB_GB1000000_20270131.txt",
				"sct2_Description_Snapshot-en-US_GB1000000_20270131.txt");
		assertEquals(Optional.of("sct2_Description_Snapshot-en-US_GB1000000_20270131.txt"),
				EquivalentReleaseFileMatcher.forPreviousRelease("sct2_DescriptionEdition_Snapshot-en-us_GB1000000_20270531.txt").apply(previousFiles));
		assertEquals(Optional.of("sct2_Description_Snapshot-en-GB_GB1000000_20270131.txt"),
				EquivalentReleaseFileMatcher.forPreviousRelease("sct2_DescriptionEdition_Snapshot-en_GB1000000_20270531.txt").apply(previousFiles));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "null", textBlock = """
			Readme_en_20270101.txt
			release_package_information.json
			null
			""")
	void nonRf2FilesHaveNoKeyAndMatchNothing(String fileName) {
		assertEquals(Optional.empty(), EquivalentReleaseFileMatcher.forPreviousRelease(fileName).apply(List.of("sct2_Concept_Snapshot_INT_20270101.txt")));
		if (fileName != null) {
			assertEquals(Optional.empty(), EquivalentReleaseFileMatcher.forDependencyRelease(fileName).apply(List.of(fileName)));
		}
	}
}
