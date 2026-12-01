package org.ihtsdo.buildcloud.core.service;

import org.ihtsdo.otf.naming.PackageType;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.ihtsdo.otf.rest.exception.BadConfigurationException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;

import static java.lang.String.format;

/**
 * Resolves the package type (Edition, Extension or Derivative) of a code system.
 */
@Service
public class PackageTypeService {

	private final TermServerService termServerService;

	public PackageTypeService(TermServerService termServerService) {
		this.termServerService = termServerService;
	}

	/**
	 * The package type, e.g. {@code Edition}, of the code system that the branch belongs to, for code systems on the
	 * current naming convention. The branch belongs to the code system with the longest branch path that is the branch
	 * itself or one of its ancestors. Empty when there is no branch path, no code system holds the branch, the code
	 * system is on the legacy naming convention or the code system has no package type.
	 */
	public Optional<String> getPackageType(String branchPath) throws BadConfigurationException {
		if (!StringUtils.hasText(branchPath)) {
			return Optional.empty();
		}
		Optional<CodeSystem> codeSystem = termServerService.getCodeSystems().stream()
				.filter(c -> isOnBranch(branchPath, c.getBranchPath()))
				.max(Comparator.comparingInt(c -> c.getBranchPath().length()));
		if (codeSystem.isEmpty() || codeSystem.get().isLegacyNamingConvention()) {
			return Optional.empty();
		}
		return toPackageTypeTag(codeSystem.get());
	}

	/**
	 * The code system's package type as it appears in names, e.g. {@code Edition}. Accepts the tag or the enum name in
	 * any case. Empty when the code system has no package type.
	 *
	 * @throws BadConfigurationException when the package type is not recognised
	 */
	public static Optional<String> toPackageTypeTag(CodeSystem codeSystem) throws BadConfigurationException {
		String packageType = codeSystem.getPackageType();
		if (!StringUtils.hasText(packageType)) {
			return Optional.empty();
		}
		String trimmed = packageType.trim();
		PackageType type = Arrays.stream(PackageType.values())
				.filter(t -> t.getTag().equalsIgnoreCase(trimmed) || t.name().equalsIgnoreCase(trimmed))
				.findFirst()
				.orElseThrow(() -> new BadConfigurationException(format("Unknown package type %s for code system %s.", packageType, codeSystem.getShortName())));
		return Optional.of(type.getTag());
	}

	private static boolean isOnBranch(String branchPath, String codeSystemBranchPath) {
		return StringUtils.hasText(codeSystemBranchPath)
				&& (branchPath.equals(codeSystemBranchPath) || branchPath.startsWith(codeSystemBranchPath + "/"));
	}
}
