package org.ihtsdo.buildcloud.core.service.validation;

import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.entity.BuildConfiguration;
import org.ihtsdo.buildcloud.core.service.CodeSystemNamingService;
import org.ihtsdo.otf.naming.NamingConventions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.ihtsdo.otf.naming.NamingConvention.CURRENT;
import static org.ihtsdo.otf.naming.NamingConvention.LEGACY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReleaseNamingValidatorTest {

	private static final String LEGACY_PACKAGE = "SnomedCT_InternationalRF2_PRODUCTION_20250101T120000Z";
	private static final String CURRENT_PACKAGE = "SnomedCT_InternationalEdition_PRODUCTION_20270101T120000Z";
	private static final String LEGACY_FILE = "der2_cRefset_AssociationReferenceSnapshot_INT_20250101.txt";
	private static final String CURRENT_FILE = "der2_cRefsetEdition_AssociationSnapshot_INT_20270101.txt";

	private CodeSystemNamingService codeSystemNamingService;
	private ReleaseNamingValidator validator;

	@BeforeEach
	void setUp() {
		codeSystemNamingService = mock(CodeSystemNamingService.class);
		validator = new ReleaseNamingValidator(new NamingConventions(), codeSystemNamingService);
	}

	@Test
	void namingConventionComesFromBuildBranch() {
		when(codeSystemNamingService.getNamingConvention("MAIN/PROJECT")).thenReturn(Optional.of(CURRENT));
		when(codeSystemNamingService.getNamingConvention("MAIN/SNOMEDCT-NO")).thenReturn(Optional.of(LEGACY));

		assertEquals(CURRENT, validator.getNamingConvention(build("MAIN/PROJECT", "MAIN/SNOMEDCT-NO")));
		assertEquals(LEGACY, validator.getNamingConvention(build(null, "MAIN/SNOMEDCT-NO")));
		assertEquals(LEGACY, validator.getNamingConvention(build("", "MAIN/SNOMEDCT-NO")));
	}

	@Test
	void namingConventionUnknownWithoutBranchOrCodeSystem() {
		when(codeSystemNamingService.getNamingConvention("MAIN/OTHER")).thenReturn(Optional.empty());

		assertNull(validator.getNamingConvention(build(null, null)));
		assertNull(validator.getNamingConvention(build("MAIN/OTHER", null)));
		assertNull(validator.getNamingConvention(new Build()));
		verify(codeSystemNamingService, never()).getNamingConvention(null);
	}

	@Test
	void namingConventionUnknownWhenCodeSystemsCanNotBeLoaded() {
		when(codeSystemNamingService.getNamingConvention("MAIN")).thenThrow(new IllegalStateException("Terminology server unavailable"));

		assertNull(validator.getNamingConvention(build("MAIN", null)));
	}

	@Test
	void packageNamesFollowTheCodeSystemConvention() {
		assertTrue(validator.isValidPackageName(LEGACY_PACKAGE, LEGACY));
		assertFalse(validator.isValidPackageName(LEGACY_PACKAGE, CURRENT));
		assertTrue(validator.isValidPackageName(CURRENT_PACKAGE, CURRENT));
		assertTrue(validator.isValidPackageName("xSnomedCT_BelgianExtension-11000172109_BETA_20270315T120000Z", CURRENT));
	}

	@Test
	void packageNamesFollowingEitherConventionAreAcceptedWhenConventionUnknown() {
		assertTrue(validator.isValidPackageName(LEGACY_PACKAGE, null));
		assertTrue(validator.isValidPackageName(CURRENT_PACKAGE, null));
		assertFalse(validator.isValidPackageName("SnomedCT_Release_20140731", null));
	}

	@Test
	void fileNamesFollowTheCodeSystemConvention() {
		assertTrue(validator.isValidFileName(LEGACY_FILE, LEGACY));
		assertFalse(validator.isValidFileName(LEGACY_FILE, CURRENT));
		assertTrue(validator.isValidFileName(CURRENT_FILE, CURRENT));
		assertTrue(validator.isValidFileName("sct2_ConceptEdition_Snapshot_INT_20270101.txt", CURRENT));
		assertTrue(validator.isValidFileName("sct2_Concept_Snapshot_INT_20270101.txt", CURRENT));
		assertFalse(validator.isValidFileName("sct2_Concept_NotKnown_INT_20270101.txt", CURRENT));
		assertFalse(validator.isValidFileName("sct2_Concept_NotKnown_INT_20270101.txt", LEGACY));
	}

	@Test
	void fileNamesFollowingEitherConventionAreAcceptedWhenConventionUnknown() {
		assertTrue(validator.isValidFileName(LEGACY_FILE, null));
		assertTrue(validator.isValidFileName(CURRENT_FILE, null));
		assertFalse(validator.isValidFileName("der2_cRefset_LanguageFull-en_20140731.txt", null));
	}

	@Test
	void ruleViolationsExplainWhyAMatchingNameIsInvalid() {
		List<String> violations = validator.getFileNameRuleViolations(LEGACY_FILE, CURRENT);
		assertEquals(1, violations.size());
		assertTrue(violations.get(0).contains("use 'Association' instead of 'AssociationReference'"), violations.get(0));

		assertTrue(validator.getFileNameRuleViolations(CURRENT_FILE, CURRENT).isEmpty());
		assertTrue(validator.getFileNameRuleViolations("sct2_Concept_NotKnown_INT_20270101.txt", CURRENT).isEmpty());
		assertTrue(validator.getFileNameRuleViolations(LEGACY_FILE, null).isEmpty());
	}

	@Test
	void packageNameRuleViolationsOnlyApplyToCurrentConvention() {
		List<String> managedService = validator.getPackageNameRuleViolations("SnomedCT_ManagedServiceBE_PRODUCTION_20270315T120000Z", CURRENT);
		assertEquals(1, managedService.size());
		assertTrue(managedService.get(0).contains("'ManagedService' product option is not allowed"), managedService.get(0));

		List<String> format = validator.getPackageNameRuleViolations(LEGACY_PACKAGE, CURRENT);
		assertEquals(1, format.size());
		assertTrue(format.get(0).contains("RF1/RF2 format element is not allowed"), format.get(0));

		assertTrue(validator.getPackageNameRuleViolations(CURRENT_PACKAGE, CURRENT).isEmpty());
		assertTrue(validator.getPackageNameRuleViolations("SnomedCT_ManagedServiceBE_PRODUCTION_20270315T120000Z", LEGACY).isEmpty());
		assertTrue(validator.getPackageNameRuleViolations(LEGACY_PACKAGE, LEGACY).isEmpty());
		assertTrue(validator.getPackageNameRuleViolations(LEGACY_PACKAGE, null).isEmpty());
		assertTrue(validator.getPackageNameRuleViolations("SnomedCT_Release_20140731", CURRENT).isEmpty());
	}

	@Test
	void languageButNoDialectCodeOnDescriptionFilesInCurrentConvention() {
		assertTrue(validator.isValidFileName("sct2_DescriptionEdition_Snapshot-en_INT_20270131.txt", CURRENT));
		assertTrue(validator.isValidFileName("sct2_TextDefinition_Delta-en_INT_20270131.txt", CURRENT));
		assertTrue(validator.isValidFileName("sct2_TextDefinitionExtension_Delta-de_CH1000195_20270131.txt", CURRENT));
		assertTrue(validator.isValidFileName("der2_cRefsetEdition_LanguageSnapshot-en_INT_20270131.txt", CURRENT));
		assertTrue(validator.isValidFileName("der2_cRefsetExtension_LanguageSnapshot-nl-be-gp_BE1000172_20270131.txt", CURRENT));

		assertFalse(validator.isValidFileName("sct2_DescriptionEdition_Snapshot_INT_20270131.txt", CURRENT));
		assertFalse(validator.isValidFileName("sct2_TextDefinition_Delta_INT_20270131.txt", CURRENT));
		assertFalse(validator.isValidFileName("sct2_DescriptionExtension_Snapshot-de-ch_CH1000195_20270131.txt", CURRENT));
		assertFalse(validator.isValidFileName("sct2_TextDefinitionExtension_Delta-en-AU_AU1000036_20270131.txt", CURRENT));
		assertFalse(validator.isValidFileName("der2_cRefsetEdition_LanguageSnapshot_INT_20270131.txt", CURRENT));

		List<String> violations = validator.getFileNameRuleViolations("sct2_DescriptionEdition_Snapshot-en_INT_20270131.txt", CURRENT);
		assertTrue(violations.isEmpty(), violations.toString());
		violations = validator.getFileNameRuleViolations("sct2_DescriptionEdition_Snapshot_INT_20270131.txt", CURRENT);
		assertEquals(1, violations.size(), violations.toString());
		assertTrue(violations.get(0).contains("e.g. Snapshot-en"), violations.get(0));
		violations = validator.getFileNameRuleViolations("sct2_DescriptionExtension_Snapshot-de-ch_CH1000195_20270131.txt", CURRENT);
		assertEquals(1, violations.size(), violations.toString());
		assertTrue(violations.get(0).contains("use '-de' instead of '-de-ch'"), violations.get(0));
		violations = validator.getFileNameRuleViolations("xsct2_TextDefinitionEdition_Full-en-GB_INT_20270131.txt", CURRENT);
		assertEquals(1, violations.size(), violations.toString());
		assertTrue(violations.get(0).contains("use '-en' instead of '-en-GB'"), violations.get(0));
		violations = validator.getFileNameRuleViolations("der2_cRefsetEdition_LanguageSnapshot_INT_20270131.txt", CURRENT);
		assertEquals(1, violations.size(), violations.toString());
		assertTrue(violations.get(0).contains("e.g. LanguageSnapshot-en"), violations.get(0));

		assertTrue(validator.isValidFileName("sct2_Description_Snapshot-en_INT_20250131.txt", LEGACY));
		assertTrue(validator.getFileNameRuleViolations("sct2_Description_Snapshot-en_INT_20250131.txt", LEGACY).isEmpty());
		assertTrue(validator.isValidFileName("sct2_Description_Snapshot-de-ch_CH1000195_20250131.txt", LEGACY));
		assertTrue(validator.getFileNameRuleViolations("sct2_Description_Snapshot-de-ch_CH1000195_20250131.txt", LEGACY).isEmpty());
	}

	@Test
	void conventionDescriptions() {
		assertEquals("[x prefix if applicable]SnomedCT_[Product][PackageType(optional)][-ModuleId(optional)]_[ReleaseStatus]_[ReleaseDate]T[ReleaseTime]Z[.Extension(optional)]",
				validator.getPackageNameConvention(CURRENT));
		assertEquals("[x prefix if applicable]SnomedCT_[Product][PackageType(optional)][Format(optional)]_[ReleaseStatus][_Country|Namespace(optional)]_[ReleaseDate]T[ReleaseTime]Z[.Extension(optional)]",
				validator.getPackageNameConvention(LEGACY));
		assertEquals(validator.getPackageNameConvention(LEGACY), validator.getPackageNameConvention(null));
		assertEquals("[x prefix if applicable]<FileType>_<ContentType><PackageType(optional)>_<ContentSubType>_<Country|Namespace>_<VersionDate><.Extension(optional)>",
				validator.getFileNameConvention(CURRENT));
		assertEquals("[x prefix if applicable]<FileType>_<ContentType>_<ContentSubType>_<Country|Namespace>_<VersionDate><.Extension(optional)>",
				validator.getFileNameConvention(null));
	}

	@Test
	void contentTypeIgnoresPackageTypeTag() {
		assertEquals(Optional.of("Relationship"), ReleaseNamingValidator.getContentType("sct2_Relationship_Delta_INT_20270101.txt"));
		assertEquals(Optional.of("Relationship"), ReleaseNamingValidator.getContentType("sct2_RelationshipEdition_Delta_INT_20270101.txt"));
		assertEquals(Optional.of("StatedRelationship"), ReleaseNamingValidator.getContentType("xrel2_StatedRelationshipExtension_Delta_BE1000172_20270101.txt"));
		assertEquals(Optional.of("RelationshipConcreteValues"), ReleaseNamingValidator.getContentType("sct2_RelationshipConcreteValuesDerivative_Delta_INT_20270101.txt"));
		assertEquals(Optional.of("Refset"), ReleaseNamingValidator.getContentType("Delta/Refset/der2_RefsetEdition_SimpleDelta_INT_20270101.txt"));
		assertEquals(Optional.of("Edition"), ReleaseNamingValidator.getContentType("sct2_Edition_Delta_INT_20270101.txt"));
		assertEquals(Optional.empty(), ReleaseNamingValidator.getContentType("Readme_20270101.txt"));
		assertEquals(Optional.empty(), ReleaseNamingValidator.getContentType(null));
	}

	private static Build build(String branchPath, String defaultBranchPath) {
		BuildConfiguration configuration = new BuildConfiguration();
		configuration.setBranchPath(branchPath);
		configuration.setDefaultBranchPath(defaultBranchPath);
		return new Build(new Date(), "international", "product", configuration, null);
	}
}
