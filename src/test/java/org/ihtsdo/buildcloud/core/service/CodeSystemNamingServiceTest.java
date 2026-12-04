package org.ihtsdo.buildcloud.core.service;

import org.ihtsdo.otf.naming.NamingConvention;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.ihtsdo.otf.rest.exception.BadConfigurationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CodeSystemNamingServiceTest {

	private TermServerService termServerService;
	private CodeSystemNamingService service;

	@BeforeEach
	void setUp() {
		termServerService = mock(TermServerService.class);
		service = new CodeSystemNamingService(termServerService);
	}

	@Test
	void packageTypeForReleaseInformationComesFromBuildBranchCodeSystem() throws Exception {
		mockCodeSystems(codeSystem("SNOMEDCT", "MAIN", false, "Edition"),
				codeSystem("SNOMEDCT-BE", "MAIN/SNOMEDCT-BE", false, "EXTENSION"),
				codeSystem("SNOMEDCT-NO", "MAIN/SNOMEDCT-NO", true, "Extension"),
				codeSystem("SNOMEDCT-XX", "MAIN/SNOMEDCT-XX", false, null));

		assertEquals(Optional.of("Edition"), service.getPackageType("MAIN"));
		assertEquals(Optional.of("Edition"), service.getPackageType("MAIN/2027-01-31"));
		assertEquals(Optional.of("Extension"), service.getPackageType("MAIN/SNOMEDCT-BE"));
		assertEquals(Optional.of("Extension"), service.getPackageType("MAIN/SNOMEDCT-BE/BE-2027"));
		assertEquals(Optional.of("Edition"), service.getPackageType("MAIN/SNOMEDCT-BEX"));
		assertEquals(Optional.empty(), service.getPackageType("MAIN/SNOMEDCT-NO/NO-2027"));
		assertEquals(Optional.empty(), service.getPackageType("MAIN/SNOMEDCT-XX"));
		assertEquals(Optional.empty(), service.getPackageType(null));
		assertEquals(Optional.empty(), service.getPackageType(""));
	}

	@Test
	void packageTypeForReleaseInformationRejectsUnknownPackageType() {
		mockCodeSystems(codeSystem("SNOMEDCT", "MAIN", false, "Release"));
		assertThrows(BadConfigurationException.class, () -> service.getPackageType("MAIN/PROJECT"));
	}

	@Test
	void noPackageTypeForReleaseInformationOutsideCodeSystems() throws Exception {
		mockCodeSystems(codeSystem("SNOMEDCT-BE", "MAIN/SNOMEDCT-BE", false, "Extension"));
		assertEquals(Optional.empty(), service.getPackageType("MAIN/PROJECT"));

		mockCodeSystems();
		assertEquals(Optional.empty(), service.getPackageType("MAIN"));
	}

	private void mockCodeSystems(CodeSystem... codeSystems) {
		when(termServerService.getCodeSystems()).thenReturn(List.of(codeSystems));
	}

	private static CodeSystem codeSystem(String shortName, String branchPath, boolean legacyNaming, String packageType) {
		CodeSystem codeSystem = mock(CodeSystem.class);
		when(codeSystem.getShortName()).thenReturn(shortName);
		when(codeSystem.getBranchPath()).thenReturn(branchPath);
		when(codeSystem.isLegacyNamingConvention()).thenReturn(legacyNaming);
		when(codeSystem.getPackageType()).thenReturn(packageType);
		return codeSystem;
	}

	@Test
	void namingConventionComesFromBuildBranchCodeSystem() {
		mockCodeSystems(codeSystem("SNOMEDCT", "MAIN", false, "Edition"),
				codeSystem("SNOMEDCT-NO", "MAIN/SNOMEDCT-NO", true, "Extension"));

		assertEquals(Optional.of(NamingConvention.CURRENT), service.getNamingConvention("MAIN/PROJECT"));
		assertEquals(Optional.of(NamingConvention.LEGACY), service.getNamingConvention("MAIN/SNOMEDCT-NO/NO-2027"));
		assertEquals(Optional.empty(), service.getNamingConvention(null));

		mockCodeSystems(codeSystem("SNOMEDCT-NO", "MAIN/SNOMEDCT-NO", true, "Extension"));
		assertEquals(Optional.empty(), service.getNamingConvention("MAIN/PROJECT"));
	}

	@Test
	void packageTypeTagFromCodeSystem() throws Exception {
		assertEquals(Optional.of("Derivative"), CodeSystemNamingService.toPackageTypeTag(codeSystem("X", "MAIN", true, " derivative ")));
		assertEquals(Optional.empty(), CodeSystemNamingService.toPackageTypeTag(codeSystem("X", "MAIN", false, " ")));
	}
}
