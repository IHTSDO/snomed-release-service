package org.ihtsdo.buildcloud.config;

import org.ihtsdo.buildcloud.TestConfig;
import org.ihtsdo.otf.naming.NamingConvention;
import org.ihtsdo.otf.naming.NamingConventionProperties;
import org.ihtsdo.otf.naming.NamingConventions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = TestConfig.class)
class NamingConventionConfigTest {

	@Autowired
	private NamingConventions namingConventions;

	@Test
	void blankPropertiesUseDefaultPatterns() {
		assertEquals(NamingConventionProperties.DEFAULT_LEGACY_PACKAGE_PATTERN, namingConventions.getPackagePattern(NamingConvention.LEGACY).pattern());
		assertEquals(NamingConventionProperties.DEFAULT_LEGACY_FILE_PATTERN, namingConventions.getFilePattern(NamingConvention.LEGACY).pattern());
		assertEquals(NamingConventionProperties.DEFAULT_CURRENT_PACKAGE_PATTERN, namingConventions.getPackagePattern(NamingConvention.CURRENT).pattern());
		assertEquals(NamingConventionProperties.DEFAULT_CURRENT_FILE_PATTERN, namingConventions.getFilePattern(NamingConvention.CURRENT).pattern());
	}

	@Test
	void namingConventionsValidateReleaseNames() {
		assertTrue(namingConventions.isValidPackageName("SnomedCT_International_PRODUCTION_20270701T120000Z.zip", false));
		assertTrue(namingConventions.isValidPackageName("SnomedCT_InternationalRF2_PRODUCTION_20250101T120000Z.zip", true));
		assertTrue(namingConventions.validateFileName("sct2_ConceptEdition_Full_INT_20270701.txt", false).isEmpty());
		assertTrue(namingConventions.validateFileName("der2_cRefset_AssociationEditionSnapshot_INT_20270701.txt", false).isEmpty());
	}
}
