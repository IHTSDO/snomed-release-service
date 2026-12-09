package org.ihtsdo.buildcloud.rest.controller;

import org.ihtsdo.buildcloud.core.service.PermissionService;
import org.ihtsdo.buildcloud.core.service.TermServerService;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Only release admins, globally or of the code system, can switch a code system's naming convention.
 */
class CodeSystemControllerTest {

	private static final String SHORT_NAME = "SNOMEDCT-BE";

	private TermServerService termServerService;
	private PermissionService permissionService;
	private CodeSystemController controller;

	@BeforeEach
	void setUp() {
		termServerService = mock(TermServerService.class);
		permissionService = mock(PermissionService.class);
		controller = new CodeSystemController(termServerService, permissionService);
	}

	@Test
	void globalReleaseAdminCanSwitchToCurrentNamingConvention() {
		givenRoles(Map.of(PermissionService.GLOBAL_ROLE, Set.of("RELEASE_ADMIN")));
		CodeSystem updated = codeSystem(false);
		when(termServerService.updateNamingConvention(SHORT_NAME, false)).thenReturn(updated);

		ResponseEntity<CodeSystem> response = controller.updateNamingConvention(SHORT_NAME, false);

		assertSame(updated, response.getBody());
		assertFalse(response.getBody().isLegacyNamingConvention());
		assertTrue(response.getBody().getUserRoles().isEmpty());
	}

	@Test
	void codeSystemReleaseAdminCanSwitchBackToLegacyNamingConvention() {
		givenRoles(Map.of(PermissionService.GLOBAL_ROLE, Set.of(), SHORT_NAME, Set.of("RELEASE_ADMIN")));
		when(termServerService.updateNamingConvention(SHORT_NAME, true)).thenReturn(codeSystem(true));

		assertTrue(controller.updateNamingConvention(SHORT_NAME, true).getBody().isLegacyNamingConvention());
	}

	@Test
	void releaseManagerCanNotSwitchNamingConvention() {
		givenRoles(Map.of(PermissionService.GLOBAL_ROLE, Set.of("RELEASE_MANAGER"), SHORT_NAME, Set.of("RELEASE_MANAGER", "RELEASE_LEAD")));

		assertThrows(AccessDeniedException.class, () -> controller.updateNamingConvention(SHORT_NAME, false));
		verify(termServerService, never()).updateNamingConvention(anyString(), anyBoolean());
	}

	@Test
	void adminOfAnotherCodeSystemCanNotSwitchNamingConvention() {
		givenRoles(Map.of("SNOMEDCT-NO", Set.of("RELEASE_ADMIN")));

		assertThrows(AccessDeniedException.class, () -> controller.updateNamingConvention(SHORT_NAME, false));
		verify(termServerService, never()).updateNamingConvention(anyString(), anyBoolean());
	}

	private void givenRoles(Map<String, Set<String>> roles) {
		when(permissionService.getRolesForLoggedInUser()).thenReturn(roles);
	}

	private static CodeSystem codeSystem(boolean legacyNamingConvention) {
		CodeSystem codeSystem = new CodeSystem();
		codeSystem.setLegacyNamingConvention(legacyNamingConvention);
		codeSystem.setUserRoles(Set.of("ADMIN"));
		return codeSystem;
	}
}
