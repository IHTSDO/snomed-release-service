package org.ihtsdo.buildcloud.core.manifest.generation;

import org.ihtsdo.buildcloud.core.dao.ReleaseCenterDAO;
import org.ihtsdo.buildcloud.core.entity.BuildConfiguration;
import org.ihtsdo.buildcloud.core.entity.ManifestConfig;
import org.ihtsdo.buildcloud.core.entity.ReleaseCenter;
import org.ihtsdo.buildcloud.core.service.TermServerService;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.ConceptMiniPojo;
import org.ihtsdo.otf.rest.exception.BadConfigurationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Refset file names in the generated manifest follow the release center code system's naming convention.
 */
class ReleaseManifestServiceNamingTest {

	private static final String RELEASE_CENTER = "INT";
	private static final String MODULE_ID = "900000000000207008";
	private static final String ASSOCIATION_REFSET = "900000000000527005";
	private static final String SIMPLE_REFSET = "734138000";
	private static final String EXTERNAL_SIMPLE_REFSET = "1234567001";
	private static final String MEMBER_ANNOTATION_REFSET = "1292995002";
	private static final Pattern FILE_NAME = Pattern.compile("Name=\"([^\"]+)\"");

	private TermServerService termServerService;
	private ReleaseManifestService service;

	@BeforeEach
	void setUp() {
		termServerService = mock(TermServerService.class);
		ReleaseCenterDAO releaseCenterDAO = mock(ReleaseCenterDAO.class);
		when(releaseCenterDAO.find(RELEASE_CENTER)).thenReturn(new ReleaseCenter("International", RELEASE_CENTER, "SNOMEDCT"));

		Map<String, ConceptMiniPojo> refsets = new LinkedHashMap<>();
		refsets.put(ASSOCIATION_REFSET, refset(ASSOCIATION_REFSET, "Content", "AssociationReference", "c", List.of("targetComponentId")));
		refsets.put(SIMPLE_REFSET, refset(SIMPLE_REFSET, "Content", "Simple", "", List.of()));
		refsets.put(MEMBER_ANNOTATION_REFSET, refset(MEMBER_ANNOTATION_REFSET, "Metadata", "MemberAnnotationStringValue", "sscs",
				List.of("referencedMemberId", "languageDialectCode", "typeId", "value")));
		when(termServerService.getRefsetsWithTypeInformation("MAIN", null)).thenReturn(refsets);

		service = new ReleaseManifestService(termServerService, releaseCenterDAO);
	}

	@Test
	void currentNamingUsesRenamedRefsetFiles() throws Exception {
		String manifest = generate(false, true);

		assertHasFile(manifest, "der2_cRefset_AssociationSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_cRefset_AssociationFull_INT_20270131.txt");
		assertHasFile(manifest, "der2_Refset_" + SIMPLE_REFSET + "SimpleSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_Refset_" + EXTERNAL_SIMPLE_REFSET + "SimpleSnapshot_INT_20270131.txt");
		assertNoFileNameContains(manifest, "AssociationReference");
		assertNoFileNameContains(manifest, "SimpleRefset");
	}

	@Test
	void currentNamingKeepsSharedSimpleRefsetFile() throws Exception {
		String manifest = generate(false, false);

		assertHasFile(manifest, "der2_Refset_SimpleSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_cRefset_AssociationSnapshot_INT_20270131.txt");
	}

	@Test
	void legacyNamingKeepsLegacyRefsetFiles() throws Exception {
		String manifest = generate(true, true);

		assertHasFile(manifest, "der2_cRefset_AssociationReferenceSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_cRefset_AssociationReferenceFull_INT_20270131.txt");
		assertHasFile(manifest, "der2_Refset_" + SIMPLE_REFSET + "SimpleRefsetSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_Refset_" + EXTERNAL_SIMPLE_REFSET + "SimpleRefsetSnapshot_INT_20270131.txt");
		assertNoFileNameContains(manifest, "_AssociationSnapshot_");
	}

	@Test
	void currentNamingAddsPackageTypeWhenConfigured() throws Exception {
		String manifest = generate(false, true, true, "Edition");

		assertHasFile(manifest, "sct2_ConceptEdition_Snapshot_INT_20270131.txt");
		assertHasFile(manifest, "sct2_DescriptionEdition_Snapshot-en_INT_20270131.txt");
		assertHasFile(manifest, "sct2_TextDefinitionEdition_Snapshot-en_INT_20270131.txt");
		assertHasFile(manifest, "sct2_ConceptEdition_Full_INT_20270131.txt");
		assertHasFile(manifest, "der2_cRefsetEdition_AssociationSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_cRefsetEdition_AssociationFull_INT_20270131.txt");
		assertHasFile(manifest, "der2_RefsetEdition_" + SIMPLE_REFSET + "SimpleSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_sscsRefsetEdition_MemberAnnotationStringValueSnapshot_INT_20270131.txt");
		assertHasFile(manifest, "Readme_en_20270131.txt");
	}

	@Test
	void packageTypeAcceptsEnumName() throws Exception {
		String manifest = generate(false, false, true, "EXTENSION");

		assertHasFile(manifest, "sct2_ConceptExtension_Snapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_RefsetExtension_SimpleSnapshot_INT_20270131.txt");
	}

	@Test
	void packageTypeNotAddedUnlessConfigured() throws Exception {
		String manifest = generate(false, true, false, "Edition");

		assertHasFile(manifest, "sct2_Concept_Snapshot_INT_20270131.txt");
		assertNoFileNameContains(manifest, "Edition");
	}

	@Test
	void packageTypeNotAddedForLegacyNaming() throws Exception {
		String manifest = generate(true, true, true, "Edition");

		assertHasFile(manifest, "sct2_Concept_Snapshot_INT_20270131.txt");
		assertHasFile(manifest, "der2_cRefset_AssociationReferenceSnapshot_INT_20270131.txt");
		assertNoFileNameContains(manifest, "Edition");
	}

	@Test
	void packageTypeNotAddedWhenCodeSystemHasNone() throws Exception {
		for (String packageType : Arrays.asList(null, "", " ")) {
			String manifest = generate(false, true, true, packageType);

			assertHasFile(manifest, "sct2_Concept_Snapshot_INT_20270131.txt");
			assertHasFile(manifest, "der2_cRefset_AssociationSnapshot_INT_20270131.txt");
		}
	}

	@Test
	void unknownPackageTypeIsRejected() {
		assertThrows(BadConfigurationException.class, () -> generate(false, true, true, "Release"));
	}

	private String generate(boolean legacyNaming, boolean packageSimpleRefsetsIndividually) throws Exception {
		return generate(legacyNaming, packageSimpleRefsetsIndividually, false, null);
	}

	private String generate(boolean legacyNaming, boolean packageSimpleRefsetsIndividually, boolean includePackageType, String packageType) throws Exception {
		CodeSystem codeSystem = mock(CodeSystem.class);
		when(codeSystem.getShortName()).thenReturn("SNOMEDCT");
		when(codeSystem.getLanguages()).thenReturn(Map.of("en", "English"));
		when(codeSystem.isLegacyNamingConvention()).thenReturn(legacyNaming);
		when(codeSystem.getPackageType()).thenReturn(packageType);
		when(termServerService.getCodeSystems()).thenReturn(List.of(codeSystem));

		ManifestConfig manifestConfig = new ManifestConfig();
		manifestConfig.setProductName("International");
		manifestConfig.setProductNamespace("INT");
		manifestConfig.setPackageSimpleRefsetsIndividually(packageSimpleRefsetsIndividually);
		manifestConfig.setIncludePackageTypeInFileNames(includePackageType);
		manifestConfig.setIncludedExternalSimpleRefsets(EXTERNAL_SIMPLE_REFSET);

		BuildConfiguration configuration = new BuildConfiguration();
		configuration.setBranchPath("MAIN");
		configuration.setEffectiveTimeFormatted("2027-01-31");
		configuration.setJustPackage(true);

		return service.generateManifestXml(manifestConfig, RELEASE_CENTER, configuration, List.of(MODULE_ID));
	}

	private static void assertHasFile(String manifest, String fileName) {
		assertTrue(manifest.contains("Name=\"" + fileName + "\""), () -> "Missing " + fileName + " in manifest:\n" + manifest);
	}

	private static void assertNoFileNameContains(String manifest, String text) {
		Matcher fileNames = FILE_NAME.matcher(manifest);
		while (fileNames.find()) {
			assertFalse(fileNames.group(1).contains(text), () -> "Unexpected " + text + " in manifest:\n" + manifest);
		}
	}

	private static ConceptMiniPojo refset(String conceptId, String exportDir, String name, String fieldTypes, List<String> fieldNames) {
		ConceptMiniPojo refset = new ConceptMiniPojo(conceptId);
		refset.setActive(true);
		refset.setModuleId(MODULE_ID);
		refset.setPt(new ConceptMiniPojo.DescriptionMiniPojo(name + " reference set", "en"));
		Map<String, Object> fileConfiguration = new HashMap<>();
		fileConfiguration.put("exportDir", exportDir);
		fileConfiguration.put("name", name);
		fileConfiguration.put("fieldTypes", fieldTypes);
		fileConfiguration.put("fieldNameList", fieldNames);
		refset.addExtraField("referenceSetType", Map.of("fileConfiguration", fileConfiguration));
		return refset;
	}
}
