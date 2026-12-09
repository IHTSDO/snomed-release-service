package org.ihtsdo.buildcloud.rest.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.ihtsdo.buildcloud.core.service.PermissionService;
import org.ihtsdo.buildcloud.core.service.TermServerService;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.ihtsdo.buildcloud.core.service.PermissionService.GLOBAL_ROLE;
import static org.ihtsdo.buildcloud.core.service.PermissionService.Role.RELEASE_ADMIN;

@RestController
@Tag(name = "Code Systems", description = "-")
@RequestMapping(value = "/codesystems", produces = {MediaType.APPLICATION_JSON_VALUE})
public class CodeSystemController {

    private final TermServerService termServerService;

    private final PermissionService permissionService;

    @Autowired
    public CodeSystemController(TermServerService termServerService, PermissionService permissionService) {
        this.termServerService = termServerService;
        this.permissionService = permissionService;
    }

    @GetMapping
    @Operation(summary = "List code systems",
            description = "List all code systems")
    public ResponseEntity<List<CodeSystem>> listCodeSystems(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            throw new AccessDeniedException("Access is denied");
        }
        List<CodeSystem> codeSystems = termServerService.getCodeSystems();
        codeSystems.forEach(codeSystem -> codeSystem.setUserRoles(Collections.emptySet()));
        return new ResponseEntity<>(codeSystems, HttpStatus.OK);
    }

    @PutMapping(value = "/{shortName}/naming-convention")
    @Operation(summary = "Set the naming convention of a code system",
            description = "Switches the code system between the legacy (true) and the current (false) release file and package naming convention. "
                    + "Only release admins, globally or of the code system, can do this; the terminology server also requires the user to be an admin of the code system.")
    public ResponseEntity<CodeSystem> updateNamingConvention(@PathVariable String shortName, @RequestParam boolean legacyNamingConvention) {
        if (!isReleaseAdmin(shortName)) {
            throw new AccessDeniedException("Only a release admin can change the naming convention of code system " + shortName + ".");
        }
        CodeSystem codeSystem = termServerService.updateNamingConvention(shortName, legacyNamingConvention);
        codeSystem.setUserRoles(Collections.emptySet());
        return new ResponseEntity<>(codeSystem, HttpStatus.OK);
    }

    private boolean isReleaseAdmin(String codeSystemShortName) {
        Map<String, Set<String>> roles = permissionService.getRolesForLoggedInUser();
        return roles.getOrDefault(GLOBAL_ROLE, Collections.emptySet()).contains(RELEASE_ADMIN.name())
                || roles.getOrDefault(codeSystemShortName, Collections.emptySet()).contains(RELEASE_ADMIN.name());
    }

}
