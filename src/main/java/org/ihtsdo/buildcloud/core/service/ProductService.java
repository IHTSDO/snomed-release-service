package org.ihtsdo.buildcloud.core.service;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.ihtsdo.buildcloud.core.entity.Product;
import org.ihtsdo.buildcloud.core.service.helper.FilterOption;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ProductService extends EntityService<Product> {

	List<String> PRODUCT_LINKS = List.of("manifest", "builds");

	String NAME = "name";
	String EFFECTIVE_TIME = "effectiveTime";
	String README_HEADER = "readmeHeader";
	String JUST_PACKAGE = "justPackage";
	String FIRST_TIME_RELEASE = "firstTimeRelease";
	String BETA_RELEASE = "betaRelease";
	String DAILY_BUILD = "dailyBuild";
	String FREQUENT_RELEASE = "frequentRelease";
	String EXCLUDE_ADDITIONAL_RELATIONSHIPS = "excludeAdditionalRelationships";
	String PREVIOUS_PACKAGE = "previousPackage";
	String PREVIOUS_PUBLISHED_PACKAGE = "previousPublishedPackage";
	String README_END_DATE = "readmeEndDate";
	String WORKBENCH_DATA_FIXES_REQUIRED = "workbenchDataFixesRequired";
	String INPUT_FILES_FIXES_REQUIRED = "inputFilesFixesRequired";
	String CREATE_LEGACY_IDS = "createLegacyIds";
	String CUSTOM_REFSET_COMPOSITE_KEYS = "customRefsetCompositeKeys";
	String NEW_RF2_INPUT_FILES = "newRF2InputFiles";
	String REMOVE_RF2_FILES = "removeRF2Files";
	String TRUE = "true";
	String ASSERTION_GROUP_NAMES = "assertionGroupNames";
	String RELEASE_ASSERTION_GROUP_NAMES = "releaseAssertionGroupNames";
	String EXTENSION_DEPENDENCY_RELEASE = "extensionDependencyRelease";
	String PREVIOUS_EDITION_DEPENDENCY_EFFECTIVE_DATE = "previousEditionDependencyEffectiveDate";
	String DEFAULT_NAMESPACE = "defaultNamespace";
	String NAMESPACE_ID = "namespaceId";
	String DEFAULT_MODULE_ID = "defaultModuleId";
	String MODULE_IDS = "moduleIds";
	String RELEASE_EXTENSION_AS_AN_EDITION = "releaseExtensionAsAnEdition";
	String RELEASE_AS_AN_EDITION = "releaseAsAnEdition";
	String STAND_ALONE_PRODUCT = "standAloneProduct";
	String ENABLE_DROOLS = "enableDrools";
	String ENABLE_MRCM = "enableMRCMValidation";
	String INCLUDED_PREV_RELEASE_FILES = "includePrevReleaseFiles";
	String EXCLUDE_REFSET_DESCRIPTOR_MEMBERS = "excludeRefsetDescriptorMembers";
	String EXCLUDE_LANGUAGE_REFSET_IDS = "excludeLanguageRefsetIds";
	String DROOLS_RULES_GROUP_NAMES = "droolsRulesGroupNames";
	String CLASSIFY_OUTPUT_FILES = "classifyOutputFiles";
	String LICENSE_STATEMENT = "licenseStatement";
	String LICENCE_STATEMENT = "licenceStatement";
	String ADDITIONAL_RELEASE_INFORMATION_FIELDS = "additionalReleaseInformationFields";
	String USE_CLASSIFIER_PRECONDITION_CHECKS = "useClassifierPreConditionChecks";
	String CONCEPT_PREFERRED_TERMS = "conceptPreferredTerms";
	String DEFAULT_BRANCH_PATH = "defaultBranchPath";
	String INTERNATIONAL = "international";
	String OVERRIDDEN_SNOMEDCT_PRODUCT = "overriddenSnomedCtProduct";
	String AUTO_GENERATE_MANIFEST = "autoGenerateManifest";
	String DERIVATIVE_PRODUCT = "derivativeProduct";
	String INCLUDE_PRODUCT_NAMESPACE_IN_PACKAGE = "includeProductNamespaceInPackage";
	String PACKAGE_SIMPLE_REFSETS_INDIVIDUALLY = "packageSimpleRefsetsIndividually";
	String INCLUDE_PACKAGE_TYPE_IN_FILE_NAMES = "includePackageTypeInFileNames";
	String PRODUCT_NAME = "productName";
	String PRODUCT_NAMESPACE = "productNamespace";
	String EXCLUDED_REFSETS = "excludedRefsets";
	String EXCLUDED_RF2_FILES = "excludedRf2Files";
	String INCLUDED_EXTERNAL_SIMPLE_REFSETS = "includedExternalSimpleRefsets";
	String PACKAGE_EFFECTIVE_TIME = "packageEffectiveTime";
	Page<Product> findAll(String releaseCenterKey, Set<FilterOption> filterOptions, Pageable pageable, boolean includedLatestBuildStatusAndTags);

	Product getDailyBuildProductForCodeSystem(String codeSystemShortName);

	Page<Product> findHiddenProducts(String releaseCenterKey, Pageable pageable);

	Product find(String releaseCenterKey, String productKey, boolean includedLatestBuildStatusAndTags);

	Product create(String releaseCenterKey, String name, String overriddenSnomedCtProduct) throws BusinessServiceException;

	Product update(String releaseCenterKey, String productKey, Map<String, String> newPropertyValues) throws BusinessServiceException;

    void updateVisibility(String releaseCenterKey, String productKey, boolean visibility) throws IOException;
}
