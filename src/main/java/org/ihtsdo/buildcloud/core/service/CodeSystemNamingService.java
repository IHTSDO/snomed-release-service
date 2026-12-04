package org.ihtsdo.buildcloud.core.service;

import org.ihtsdo.otf.naming.NamingConvention;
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
 * Resolves the naming details of the code system that a branch belongs to: its naming convention and its package type
 * (Edition, Extension or Derivative).
 */
@Service
public class CodeSystemNamingService {

	private final TermServerService termServerService;

	public CodeSystemNamingService(TermServerService termServerService) {
		this.termServerService = termServerService;
	}

	/**
	 * The code system that the branch belongs to: the one with the longest branch path that is the branch itself or one
	 * of its ancestors. Empty when there is no branch path or no code system holds the branch.
	 */
	public Optional<CodeSystem> findCodeSystem(String branchPath) {
		if (!StringUtils.hasText(branchPath)) {
			return Optional.empty();
		}
		return termServerService.getCodeSystems().stream()
				.filter(c -> isOnBranch(branchPath, c.getBranchPath()))
				.max(Comparator.comparingInt(c -> c.getBranchPath().length()));
	}

	/**
	 * The naming convention of the code system that the branch belongs to. Empty when the code system can not be found.
	 */
	public Optional<NamingConvention> getNamingConvention(String branchPath) {
		return findCodeSystem(branchPath).map(c -> NamingConvention.fromLegacyFlag(c.isLegacyNamingConvention()));
	}

	/**
	 * The package type, e.g. {@code Edition}, of the code system that the branch belongs to, for code systems on the
	 * current naming convention. Empty when the code system can not be found, is on the legacy naming convention or
	 * has no package type.
	 */
	public Optional<String> getPackageType(String branchPath) throws BadConfigurationException {
		Optional<CodeSystem> codeSystem = findCodeSystem(branchPath);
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
