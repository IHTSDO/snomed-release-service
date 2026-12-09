package org.ihtsdo.buildcloud.core.service;

import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.ihtsdo.otf.rest.exception.ResourceNotFoundException;
import org.ihtsdo.sso.integration.SecurityUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Switching a code system's naming convention calls the terminology server's naming convention endpoint as the
 * logged-in user.
 */
class TermServerServiceNamingConventionTest {

	private static final String URL = "http://localhost:8080/snowstorm/snomed-ct/codesystems/SNOMEDCT-BE/naming-convention?legacyNamingConvention=false";

	private TermServerServiceImpl service;
	private MockRestServiceServer server;
	private MockedStatic<SecurityUtil> securityUtil;

	@BeforeEach
	void setUp() {
		service = spy(new TermServerServiceImpl());
		ReflectionTestUtils.setField(service, "termServerUrl", "http://localhost:8080/snowstorm/snomed-ct/");
		server = MockRestServiceServer.bindTo((RestTemplate) ReflectionTestUtils.getField(service, "restTemplate")).build();
		securityUtil = mockStatic(SecurityUtil.class);
		securityUtil.when(SecurityUtil::getAuthenticationToken).thenReturn("dev-ims-ihtsdo=token");
		securityUtil.when(SecurityUtil::getUsername).thenReturn("admin");
	}

	@AfterEach
	void tearDown() {
		securityUtil.close();
	}

	@Test
	void updatesNamingConventionAsTheLoggedInUser() {
		server.expect(requestTo(URL))
				.andExpect(method(HttpMethod.PUT))
				.andExpect(header(HttpHeaders.COOKIE, "dev-ims-ihtsdo=token"))
				.andRespond(withSuccess());
		CodeSystem other = new CodeSystem();
		CodeSystem updated = mock(CodeSystem.class);
		when(updated.getShortName()).thenReturn("SNOMEDCT-BE");
		doReturn(List.of(other, updated)).when(service).getCodeSystems();

		assertSame(updated, service.updateNamingConvention("SNOMEDCT-BE", false));
		server.verify();
	}

	@Test
	void forbiddenWhenNotAnAdminOfTheCodeSystem() {
		server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

		assertThrows(AccessDeniedException.class, () -> service.updateNamingConvention("SNOMEDCT-BE", false));
	}

	@Test
	void notFoundWhenTheCodeSystemDoesNotExist() {
		server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

		assertThrows(ResourceNotFoundException.class, () -> service.updateNamingConvention("SNOMEDCT-BE", false));
	}
}
