package org.ihtsdo.buildcloud.core.service.build.database.map;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.ihtsdo.buildcloud.core.service.build.database.RF2TableExportDAO;
import org.ihtsdo.snomed.util.rf2.schema.TableSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReferenceSetCompositeKeyPatternFactoryTest {
	
	private static final String PATTERN_WITH_FIELDS_AT_4_5_7_10 = "[^	]*	[^	]*	[^	]*	[^	]*	([^	]*	?)([^	]*	?)[^	]*	([^	]*	?)[^	]*	[^	]*	([^	]*	?).*";
	private static final String PATTERN_WITH_FIELDS_AT_4_5 = "[^	]*	[^	]*	[^	]*	[^	]*	([^	]*	?)([^	]*	?).*";
	private static final String PATTERN_WITH_FIELDS_AT_4_5_6 = "[^	]*	[^	]*	[^	]*	[^	]*	([^	]*	?)([^	]*	?)([^	]*	?).*";
	private static final String PATTERN_WITH_FIELDS_AT_4_5_6_7 = "[^	]*	[^	]*	[^	]*	[^	]*	([^	]*	?)([^	]*	?)([^	]*	?)([^	]*	?).*";
	private static final String PATTERN_WITH_FIELDS_AT_4_5_8 = "[^	]*	[^	]*	[^	]*	[^	]*	([^	]*	?)([^	]*	?)[^	]*	[^	]*	([^	]*	?).*";
	private RF2TableExportDAO dao;
	private Map<String, List<Integer>> customRefsetCompositeKeys;
	private ReferenceSetCompositeKeyPatternFactory refsetCompositeKeyPatternFactory;

	@BeforeEach
	void setUp() throws Exception {
		customRefsetCompositeKeys = new HashMap<>();
		dao = new RF2TableExportDAOImpl(customRefsetCompositeKeys);
		refsetCompositeKeyPatternFactory = new ReferenceSetCompositeKeyPatternFactory(customRefsetCompositeKeys);
	}

	@Test
	void testWithCustomRefsetCompositeKeysFromConfig() throws Exception {
 		customRefsetCompositeKeys.put("900000000000456007", Arrays.asList(4,5,6));
 		final String deltaInput = "der2_cciRefset_RefsetDescriptorDelta_INT_20140731.txt";
 		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
 		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000456007");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_6, pattern.toString());
	}
	
	@Test
	void testSimpleRefset() throws Exception {
		final String deltaInput = "rel2_Refset_SimpleDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "450990004");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5, pattern.toString());
	}
	
	@Test
	void testRefsetDescriptorDelta() throws Exception {
		final String deltaInput = "der2_cciRefset_RefsetDescriptorDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000456007");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_8, pattern.toString());
	}
	
	@Test
	void testDescriptionType() throws Exception {
		final String deltaInput = "der2_ciRefset_DescriptionTypeDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000538005");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5, pattern.toString());
	}
	
	
	@Test
	void testAttributeValue() throws Exception {
		final String deltaInput = "der2_cRefset_AttributeValueDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000490003");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5, pattern.toString());
	}
	
	
	@Test
	void testLanguageRefset() throws Exception {
		final String deltaInput = "der2_cRefset_LanguageDelta-en_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000509007");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5, pattern.toString());
	}
	
	
	@Test
	void testExtendedMapRefset() throws Exception {
		final String deltaInput = "der2_iisssccRefset_ExtendedMapDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "447562003");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_7_10, pattern.toString());
	}
	
	
	@Test
	void testComplexMapRefset() throws Exception {
		final String deltaInput = "der2_iissscRefset_ComplexMapDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "447563008");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_7_10, pattern.toString());
	}
	
	
	@Test
	void testSimpleMapRefset() throws Exception {
		final String deltaInput = "der2_sRefset_SimpleMapDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000497000");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_6, pattern.toString());
	}
	
	
	@Test
	void testModuleDependencyRefset() throws Exception {
		final String deltaInput = "der2_ssRefset_ModuleDependencyDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000534007");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_6_7, pattern.toString());
	}
	
	
	@Test
	void testAssociationReferenceRefset() throws Exception {
		final String deltaInput = "rel2_cRefset_AssociationReferenceDelta_INT_20140731.txt";
		final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(deltaInput), true);
		final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "450990004");
		assertEquals(PATTERN_WITH_FIELDS_AT_4_5_6, pattern.toString());
	}

	@Test
	void testAssociationRefsetWithCurrentNaming() throws Exception {
		final String associationFixture = "der2_cRefset_AssociationReferenceDelta_INT_20140731.txt";
		for (String deltaInput : List.of("der2_cRefset_AssociationDelta_INT_20270731.txt", "xder2_cRefsetEdition_AssociationDelta_INT_20270731.txt")) {
			final TableSchema tableSchema = dao.createTable(deltaInput, getClass().getResourceAsStream(associationFixture), true);
			final Pattern pattern = refsetCompositeKeyPatternFactory.getRefsetCompositeKeyPattern(tableSchema, "900000000000527005");
			assertEquals(PATTERN_WITH_FIELDS_AT_4_5_6, pattern.toString(), deltaInput);
		}
	}

	@Test
	void testAssociationFileNames() {
		for (String fileName : List.of(
				"der2_cRefset_AssociationReferenceSnapshot_INT_20250101.txt",
				"der2_cRefset_AssociationSnapshot_INT_20270701.txt",
				"der2_cRefsetEdition_AssociationSnapshot_INT_20270701.txt",
				"der2_cRefsetExtension_AssociationDelta_BE1000172_20270701.txt",
				"xder2_cRefsetDerivative_AssociationFull_INT_20270701.txt",
				"SnomedCT_Export/Delta/Refset/Content/der2_cRefsetEdition_AssociationDelta_INT_20270701.txt")) {
			assertTrue(ReferenceSetCompositeKeyPatternFactory.isAssociationFile(fileName), fileName);
		}
		for (String fileName : List.of(
				"der2_cRefset_AttributeValueSnapshot_INT_20270701.txt",
				"der2_cRefsetEdition_LanguageSnapshot-en_INT_20270701.txt",
				"der2_cissccRefsetEdition_MRCMAttributeDomainSnapshot_INT_20270701.txt",
				"der2_RefsetEdition_SimpleFull_INT_20261001.txt",
				"der2_RefsetExtension_163381000267102SimpleFull_KR1000267_20261215.txt",
				"sct2_ConceptEdition_Snapshot_INT_20270701.txt")) {
			assertFalse(ReferenceSetCompositeKeyPatternFactory.isAssociationFile(fileName), fileName);
		}
	}
}
