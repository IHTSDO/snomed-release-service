package org.ihtsdo.buildcloud.core.manifest.generation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import org.ihtsdo.buildcloud.core.dao.ReleaseCenterDAO;
import org.ihtsdo.buildcloud.core.entity.BuildConfiguration;
import org.ihtsdo.buildcloud.core.entity.ManifestConfig;
import org.ihtsdo.buildcloud.core.entity.ReleaseCenter;
import org.ihtsdo.buildcloud.core.manifest.generation.domain.*;
import org.ihtsdo.buildcloud.core.service.TermServerService;
import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.otf.naming.NamingConvention;
import org.ihtsdo.otf.naming.NamingConventions;
import org.ihtsdo.otf.naming.PackageType;
import org.ihtsdo.otf.rest.client.RestClientException;
import org.ihtsdo.otf.rest.client.terminologyserver.Page;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.CodeSystem;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.ConceptMiniPojo;
import org.ihtsdo.otf.rest.client.terminologyserver.pojo.RefsetMember;
import org.ihtsdo.otf.rest.exception.BadConfigurationException;
import org.ihtsdo.otf.rest.exception.BusinessServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.dataformat.xml.XmlMapper;

import java.util.*;
import java.util.stream.Collectors;

import static java.lang.String.format;
import static org.ihtsdo.buildcloud.core.manifest.generation.CollectionUtils.orEmpty;


/**
 * Service for generating manifests to be used in the snomed-release-service.
 * Manifests are used to specify the layout of an RF2 release.
 */
@Service
public class ReleaseManifestService {

    private static final String MEMBER_ANNOTATION_STRING_REFSET_ID = "1292995002";

    private static final String EXTERNALLY_MAINTAINED_SOURCE = "externally-maintained";

    private static final String SIMPLE_REFSET_EXPORT_DIR = "Content";

    private static final String SIMPLE_REFSET = "Simple";

    private static final String REFSET = "Refset";

    private static final String[][] SNAPSHOT_TO_FULL_REPLACEMENTS = {
            {"_Snapshot", "_Full"},
            {"Snapshot_", "Full_"},
            {"Snapshot-", "Full-"},
    };

    private static final String[][] DELTA_TO_SNAPSHOT_REPLACEMENTS = {
            {"_Delta", "_Snapshot"},
            {"Delta_", "Snapshot_"},
            {"Delta-", "Snapshot-"},
    };

    private static final String[][] DELTA_TO_FULL_REPLACEMENTS = {
            {"_Delta", "_Full"},
            {"Delta_", "Full_"},
            {"Delta-", "Full-"},
    };

    private static final Logger LOGGER = LoggerFactory.getLogger(ReleaseManifestService.class);

    /** The language code used when the terminology server gives none. */
    private static final String DEFAULT_LANGUAGE_CODE = "en";

    private static final ObjectMapper JSON_TREE_MAPPER = new ObjectMapper();

    private final ObjectMapper xmlMapper = XmlMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .changeDefaultPropertyInclusion(v -> v.withValueInclusion(JsonInclude.Include.NON_EMPTY))
            .build();

    private final TermServerService termServerService;

    private final ReleaseCenterDAO releaseCenterDAO;

    @Autowired
    public ReleaseManifestService(TermServerService termServerService, ReleaseCenterDAO releaseCenterDAO) {
        this.termServerService = termServerService;
        this.releaseCenterDAO = releaseCenterDAO;
    }

    @Transactional(readOnly = true)
    public String generateManifestXml(ManifestConfig manifestConfig, String releaseCenterKey, BuildConfiguration configuration, List<String> moduleIds) throws BusinessServiceException, RestClientException {
        final String branchPath = StringUtils.hasLength(configuration.getBranchPath()) ? configuration.getBranchPath() : configuration.getDefaultBranchPath();
        if (!StringUtils.hasLength(branchPath)) {
            throw new BadConfigurationException("Build branch path or product default branch path must be set.");
        }
        final String effectiveTime = configuration.getEffectiveTimeSnomedFormat();
        final boolean isDailyBuild = configuration.isDailyBuild();
        final boolean betaRelease = configuration.isBetaRelease();
        final boolean justPackage = configuration.isJustPackage();
        boolean validReleaseAdditionalInformationFields = validateReleaseAdditionalInformationFields(configuration.getAdditionalReleaseInformationFields());

        CodeSystem codeSystem = resolveCodeSystem(releaseCenterKey);
        NamingConvention namingConvention = NamingConvention.fromLegacyFlag(codeSystem.isLegacyNamingConvention());
        ManifestFilenameContext filenameContext = new ManifestFilenameContext(effectiveTime, manifestConfig.getProductNamespace(), betaRelease, isDailyBuild,
                manifestConfig.isDerivativeProduct(), namingConvention, getPackageTypeTag(manifestConfig, codeSystem, namingConvention));
        InitialManifest initial = createInitialManifest(manifestConfig, filenameContext, isDailyBuild, betaRelease, justPackage, validReleaseAdditionalInformationFields);
        addCoreComponents(codeSystem, initial.terminologyFolder(), filenameContext);

        Map<String, ConceptMiniPojo> refsets = new HashMap<>(termServerService.getRefsetsWithTypeInformation(branchPath, null));
        if (!CollectionUtils.isEmpty(manifestConfig.getExcludedRefsetsAsList())) {
            manifestConfig.getExcludedRefsetsAsList().forEach(refsets::remove);
        }

        Set<String> includedExternalSimpleRefsetIds = new HashSet<>(manifestConfig.getIncludedExternalSimpleRefsetsAsList());
        Set<String> refsetsWithMissingExportConfiguration = new HashSet<>();
        RefsetAdditionParams refsetParams = new RefsetAdditionParams(
                branchPath,
                filenameContext,
                refsetsWithMissingExportConfiguration,
                moduleIds,
                manifestConfig.isPackageSimpleRefsetsIndividually(),
                includedExternalSimpleRefsetIds
        );
        ReleaseManifestFolder refsetFolder = addRefsets(initial.contentFolder(), refsets, refsetParams);

        addEmptyMemberAnnotationStringRefsetIfMissing(refsets, branchPath, initial.contentFolder(), refsetFolder, filenameContext);

        if (!refsetsWithMissingExportConfiguration.isEmpty()) {
            throw new BusinessServiceException(format("Unable to generate build manifest file because the following refsets do not have an export configuration: %s",
                    refsetsWithMissingExportConfiguration));
        }

        if (isDailyBuild) {
            cloneFolderTreeWithRenames(initial.contentFolder(), initial.rootFolder().getOrAddFolder(RF2Constants.SNAPSHOT), DELTA_TO_SNAPSHOT_REPLACEMENTS);
            cloneFolderTreeWithRenames(initial.contentFolder(), initial.rootFolder().getOrAddFolder(RF2Constants.FULL), DELTA_TO_FULL_REPLACEMENTS);
        } else {
            cloneFolderTreeWithRenames(initial.contentFolder(), initial.rootFolder().getOrAddFolder(RF2Constants.FULL), SNAPSHOT_TO_FULL_REPLACEMENTS);
        }

        if (!CollectionUtils.isEmpty(manifestConfig.getExcludedRf2FilesAsList())) {
            initial.rootFolder().removeFilesMatching(manifestConfig.getExcludedRf2FilesAsList());
        }

        return writeManifestXml(initial.manifest(), codeSystem.getShortName());
    }

    private boolean validateReleaseAdditionalInformationFields(String additionalReleaseInformationFields) {
        if (!StringUtils.hasLength(additionalReleaseInformationFields)) {
            return false;
        }
        try {
            JsonElement jsonElement = JsonParser.parseString(additionalReleaseInformationFields);
            if (jsonElement == null || jsonElement.isJsonNull()) {
                return false;
            }
            if (jsonElement.isJsonObject() && jsonElement.getAsJsonObject().isEmpty()) {
                return false;
            }
        } catch (JsonSyntaxException _) {
            return false;
        }
        return true;
    }

    private InitialManifest createInitialManifest(ManifestConfig manifestConfig, ManifestFilenameContext filenameContext, boolean isDailyBuild, boolean betaRelease, boolean justPackage, boolean validReleaseAdditionalInformationFields) {
        String effectiveTime = filenameContext.effectiveTime();
        String formattedProductName = manifestConfig.getProductName().replace(" ", "");
        String preOrProductionType = betaRelease ? "PREPRODUCTION" : "PRODUCTION";
        String namespaceSegment = manifestConfig.isIncludeProductNamespaceInPackage() ? "_" + manifestConfig.getProductNamespace() : "";
        String rootFolderName = String.format("%sSnomedCT_%s_%s%s_%sT120000Z",
                betaRelease ? "x" : "",
                formattedProductName,
                isDailyBuild ? "DAILYBUILD_BETA" : preOrProductionType,
                namespaceSegment,
                manifestConfig.getPackageEffectiveTimeSnomedFormat() != null ? manifestConfig.getPackageEffectiveTimeSnomedFormat() : effectiveTime);
        ReleaseManifestFolder rootFolder = new ReleaseManifestFolder(rootFolderName);
        ReleaseManifest manifest = new ReleaseManifest(rootFolder);
        rootFolder.getOrAddFile(format("Readme_en_%s.txt", effectiveTime)).clearSource();
        if ((!isDailyBuild && !betaRelease && !justPackage) || (betaRelease && validReleaseAdditionalInformationFields)) {
            rootFolder.getOrAddFile("release_package_information.json").clearSource();
        }

        ReleaseManifestFolder contentFolder = rootFolder.getOrAddFolder(isDailyBuild ? RF2Constants.DELTA : RF2Constants.SNAPSHOT);
        ReleaseManifestFolder terminologyFolder = contentFolder.getOrAddFolder("Terminology");
        terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "Concept", ""));

        return new InitialManifest(manifest, rootFolder, contentFolder, terminologyFolder);
    }

    /**
     * The package type tag to add directly after the content type in RF2 file names. The tag is only added when the
     * manifest configuration asks for it, the code system is not on the legacy naming convention and the code system
     * has a package type.
     */
    private static String getPackageTypeTag(ManifestConfig manifestConfig, CodeSystem codeSystem, NamingConvention namingConvention) throws BadConfigurationException {
        if (!manifestConfig.isIncludePackageTypeInFileNames() || namingConvention == NamingConvention.LEGACY) {
            return "";
        }
        String packageType = codeSystem.getPackageType();
        if (!StringUtils.hasText(packageType)) {
            return "";
        }
        return Arrays.stream(PackageType.values())
                .filter(type -> type.getTag().equalsIgnoreCase(packageType.trim()) || type.name().equalsIgnoreCase(packageType.trim()))
                .map(PackageType::getTag)
                .findFirst()
                .orElseThrow(() -> new BadConfigurationException(format("Unknown package type %s for code system %s.", packageType, codeSystem.getShortName())));
    }

    private CodeSystem resolveCodeSystem(String releaseCenterKey) throws BusinessServiceException {
        ReleaseCenter releaseCenter = releaseCenterDAO.find(releaseCenterKey);
        List<CodeSystem> codeSystems = termServerService.getCodeSystems();
        return codeSystems.stream()
                .filter(c -> c.getShortName().equals(releaseCenter.getCodeSystem()))
                .findFirst()
                .orElseThrow(() -> new BusinessServiceException("No code system found for branch release center " + releaseCenterKey));
    }

    private void addEmptyMemberAnnotationStringRefsetIfMissing(Map<String, ConceptMiniPojo> refsets, String branchPath, ReleaseManifestFolder contentFolder,
                                                               ReleaseManifestFolder refsetFolder, ManifestFilenameContext filenameContext) throws RestClientException {
        if (refsets.containsKey(MEMBER_ANNOTATION_STRING_REFSET_ID)) {
            return;
        }
        ConceptMiniPojo annotationRefset = termServerService.getConcepts(MEMBER_ANNOTATION_STRING_REFSET_ID, branchPath, null).getItems().iterator().next();
        ReleaseManifestFolder outputFolder = getRefsetOutputFolder("Metadata", contentFolder, refsetFolder);
        ReleaseManifestFile refsetFile = getRefsetFile(filenameContext, "MemberAnnotationStringValue", "", "sscs", outputFolder);
        addRefsetAndFields(annotationRefset, refsetFile, List.of("referencedMemberId", "languageDialectCode", "typeId", "value"));
    }

    private String writeManifestXml(ReleaseManifest manifest, String codeSystemShortName) throws BusinessServiceException {
        try {
            return xmlMapper.writeValueAsString(manifest).replace(" xmlns=\"\"", "");
        } catch (JacksonException e) {
            throw new BusinessServiceException(format("Failed to write release manifest as XML for code system %s.", codeSystemShortName), e);
        }
    }

    private void addCoreComponents(CodeSystem codeSystem, ReleaseManifestFolder terminologyFolder, ManifestFilenameContext filenameContext) {
        List<String> languageCodes = getDescriptionLanguageCodes(codeSystem, filenameContext.namingConvention());
        // In the current naming convention the file names carry no language code, so one file holds every language
        for (String languageCode : languageCodes) {
            terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "Description", getLanguagePostfix(filenameContext, languageCode)))
                    .addLanguageCode(languageCode);
        }
        for (String languageCode : languageCodes) {
            terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "TextDefinition", getLanguagePostfix(filenameContext, languageCode)))
                    .addLanguageCode(languageCode);
        }
        terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "Identifier", ""));
        terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "StatedRelationship", ""));
        terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "Relationship", ""));
        terminologyFolder.getOrAddFile(getCoreComponentFilename(filenameContext, "RelationshipConcreteValues", ""));
        // OWLExpression file is added by the refset logic
    }

    /**
     * The language codes of the Description and TextDefinition content, from the languages of the code system's
     * descriptions. In the current naming convention any dialect, e.g. {@code en-AU}, is dropped and the codes are lower
     * case and listed once; the legacy convention keeps the codes as they are. When the code system lists no language,
     * {@code en} is used.
     */
    static List<String> getDescriptionLanguageCodes(CodeSystem codeSystem, NamingConvention namingConvention) {
        Map<String, String> languages = codeSystem.getLanguages();
        if (languages == null) {
            languages = Collections.emptyMap();
        }
        List<String> languageCodes = languages.keySet().stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .map(code -> namingConvention == NamingConvention.CURRENT ? toLanguageCode(code) : code)
                .distinct()
                .toList();
        if (languageCodes.isEmpty()) {
            LOGGER.warn("Code system {} lists no description language; Description and TextDefinition files use the language code {}.",
                    codeSystem.getShortName(), DEFAULT_LANGUAGE_CODE);
            return List.of(DEFAULT_LANGUAGE_CODE);
        }
        return languageCodes;
    }

    /**
     * @param languageOrDialectCode e.g. {@code en} or {@code en-AU}
     * @return the language code without any dialect, in lower case, e.g. {@code en}
     */
    static String toLanguageCode(String languageOrDialectCode) {
        int hyphen = languageOrDialectCode.indexOf('-');
        return (hyphen >= 0 ? languageOrDialectCode.substring(0, hyphen) : languageOrDialectCode).toLowerCase(Locale.ROOT);
    }

    /**
     * @return the language postfix of a Description or TextDefinition file name, e.g. {@code -en} in the legacy naming
     * convention, or empty in the current convention, whose Description and TextDefinition file names carry no language
     * code; Language refset file names keep theirs
     */
    private static String getLanguagePostfix(ManifestFilenameContext filenameContext, String languageCode) {
        return filenameContext.namingConvention() == NamingConvention.CURRENT ? "" : "-" + languageCode;
    }

    private ReleaseManifestFolder addRefsets(ReleaseManifestFolder snapshotFolder, Map<String, ConceptMiniPojo> refsets,
                                             RefsetAdditionParams refsetParams) {

        ReleaseManifestFolder refsetFolder = snapshotFolder.getOrAddFolder(REFSET);
        RefsetGenerationContext generationContext = new RefsetGenerationContext(
                refsetParams.branchPath(),
                snapshotFolder,
                refsetParams.filenameContext(),
                refsetParams.refsetsWithMissingExportConfiguration(),
                refsetFolder,
                refsetParams.moduleIds(),
                refsetParams.packagingSimpleRefsetsIndividually(),
                refsetParams.includedExternalSimpleRefsetIds()
        );
        for (ConceptMiniPojo refset : refsets.values()) {
            if (Boolean.TRUE.equals(refset.getActive())) {
                addRefset(generationContext, refset);
            }
        }
        addExternalSimpleRefsets(generationContext);
        return refsetFolder;
    }

    @SuppressWarnings("unchecked")
    private void addRefset(RefsetGenerationContext generationContext, ConceptMiniPojo refset) {

        String exportDir = null;
        String exportName = null;
        String languageCode = null;
        String fieldTypes = null;
        List<String> fieldNameList = null;

        Map<String, Object> fileConfiguration = getRefsetFileConfiguration(refset);
        if (!fileConfiguration.isEmpty()) {
            exportDir = (String) fileConfiguration.get("exportDir");
            exportName = (String) fileConfiguration.get("name");
            fieldTypes = (String) fileConfiguration.get("fieldTypes");
            fieldNameList = (List<String>) fileConfiguration.get("fieldNameList");

            if ("Language".equals(exportName)) {
                // Language refset files keep their language code in both naming conventions
                languageCode = getLangRefsetLanguageCode(generationContext.branchPath(), refset);
            } else {
                languageCode = "";
            }

            // Workaround for International maps being outdated
            if ("SimpleMapFromSCT".equals(exportName) || "SimpleMapToSCT".equals(exportName)) {
                exportName = "SimpleMap";
                fieldNameList = List.of("mapTarget");
            }
        }
        boolean isSimpleRefset = SIMPLE_REFSET.equals(exportName);
        if (generationContext.packagingSimpleRefsetsIndividually() && isSimpleRefset && generationContext.moduleIds().contains(refset.getModuleId())) {
            exportName = refset.getConceptId() + exportName + REFSET;
        }

        if (exportDir == null || fieldTypes == null) {
            generationContext.refsetsWithMissingExportConfiguration().add(refset.getConceptId());
            return;
        }
        ReleaseManifestFolder outputFolder = getRefsetOutputFolder(exportDir, generationContext.snapshotFolder(), generationContext.refsetFolder());
        ReleaseManifestFile refsetFile = getRefsetFile(generationContext.filenameContext(), exportName, languageCode, fieldTypes, outputFolder);
        addRefsetAndFields(refset, refsetFile, fieldNameList);
    }

    private void addExternalSimpleRefsets(RefsetGenerationContext generationContext) {
        for (String refsetId : generationContext.includedExternalSimpleRefsetIds()) {
            String exportName = SIMPLE_REFSET;
            if (generationContext.packagingSimpleRefsetsIndividually()) {
                exportName = refsetId + SIMPLE_REFSET + REFSET;
            }
            ReleaseManifestFolder outputFolder = getRefsetOutputFolder(SIMPLE_REFSET_EXPORT_DIR, generationContext.snapshotFolder(), generationContext.refsetFolder());
            boolean fileExists = refsetFileExists(generationContext.filenameContext(), exportName, "", "", outputFolder);
            ReleaseManifestFile refsetFile = getRefsetFile(generationContext.filenameContext(), exportName, "", "", outputFolder);
            if (!fileExists) {
                refsetFile.clearSource();
                refsetFile.addRefset(refsetId, "");
            } else {
                Set<String> existingRefsets =  refsetFile.getRefset().stream().map(ReleaseRefset::getId).collect(Collectors.toSet());
                if (!existingRefsets.contains(refsetId)) {
                    refsetFile.addRefset(refsetId, "");
                }
            }
            refsetFile.addSource(EXTERNALLY_MAINTAINED_SOURCE);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getRefsetFileConfiguration(ConceptMiniPojo refset) {
        Map<String, Object> extraFields = refset.getExtraFields();
        if (extraFields != null) {
            Map<String, Object> referenceSetType = (Map<String, Object>) extraFields.get("referenceSetType");
            if (referenceSetType != null && referenceSetType.get("fileConfiguration") != null) {
                return (Map<String, Object>) referenceSetType.get("fileConfiguration");
            }
        }
        return Collections.emptyMap();
    }

    /**
     * The language code postfix of a Language refset file, e.g. {@code -en}, from the language of the description that
     * its first member refers to; {@code -en} when the refset has no member or the language is not known.
     */
    private String getLangRefsetLanguageCode(String branchPath, ConceptMiniPojo refset) {
        String defaultPostfix = "-" + DEFAULT_LANGUAGE_CODE;
        Page<RefsetMember> refsetMembers = this.termServerService.getRefsetMembers(refset.getConceptId(), branchPath, true, 5, null);
        if (refsetMembers == null || refsetMembers.getTotal() == 0 || CollectionUtils.isEmpty(refsetMembers.getItems())) {
            return defaultPostfix;
        }
        Object referencedComponent = refsetMembers.getItems().get(0).getReferencedComponent();
        if (referencedComponent == null) {
            return defaultPostfix;
        }
        JsonNode language = JSON_TREE_MAPPER.valueToTree(referencedComponent).get("lang");
        if (language == null || !StringUtils.hasText(language.asText())) {
            LOGGER.warn("No language found on the first member of language refset {}; the file uses the language code {}.",
                    refset.getConceptId(), DEFAULT_LANGUAGE_CODE);
            return defaultPostfix;
        }
        return "-" + language.asText().trim();
    }

    private void addRefsetAndFields(ConceptMiniPojo refset, ReleaseManifestFile refsetFile, List<String> fieldNameList) {
        if (refsetFile.getField() == null) {
            for (String fieldName : fieldNameList) {
                refsetFile.addField(fieldName);
            }
        }
        refsetFile.addRefset(refset.getConceptId(), refset.getPt().getTerm());
    }

    private boolean refsetFileExists(ManifestFilenameContext filenameContext, String exportName, String languageCode, String fieldTypes, ReleaseManifestFolder outputFolder) {
        String refsetFileName = getRefsetFilename(filenameContext, exportName, languageCode, fieldTypes);
        return outputFolder.fileExists(refsetFileName);
    }

    private ReleaseManifestFile getRefsetFile(ManifestFilenameContext filenameContext, String exportName, String languageCode, String fieldTypes, ReleaseManifestFolder outputFolder) {
        String refsetFileName = getRefsetFilename(filenameContext, exportName, languageCode, fieldTypes);
        return outputFolder.getOrAddFile(refsetFileName);
    }

    private ReleaseManifestFolder getRefsetOutputFolder(String exportDir, ReleaseManifestFolder snapshotFolder, ReleaseManifestFolder refsetFolder) {
        ReleaseManifestFolder outputFolder = exportDir.startsWith("/") ? snapshotFolder : refsetFolder;
        String[] split = exportDir.split("/");
        for (String folderName : split) {
            if (!folderName.isEmpty()) {
                outputFolder = outputFolder.getOrAddFolder(folderName);
            }
        }
        return outputFolder;
    }

    private void cloneFolderTreeWithRenames(ReleaseManifestFolder source, ReleaseManifestFolder target, String[][] replacements) {
        for (ReleaseManifestFile file : orEmpty(source.getFile())) {
            target.addFile(file.copy(applyReplacements(file.getName(), replacements)));
        }
        for (ReleaseManifestFolder folder : orEmpty(source.getFolder())) {
            cloneFolderTreeWithRenames(folder, target.getOrAddFolder(folder.getName()), replacements);
        }
    }

    private static String applyReplacements(String name, String[][] pairs) {
        String result = name;
        for (String[] pair : pairs) {
            result = result.replace(pair[0], pair[1]);
        }
        return result;
    }

    private String getCoreComponentFilename(ManifestFilenameContext ctx, String exportName, String langPostfix) {
        if (ctx.isDerivative()) {
            return format("%ssct2_%s%s_%s%s%s_%s_%s.txt", ctx.betaRelease() ? "x" : "", exportName, ctx.packageTypeTag(), ctx.productNamespace(), ctx.isDailyBuild() ? RF2Constants.DELTA : RF2Constants.SNAPSHOT, langPostfix, RF2Constants.INT, ctx.effectiveTime());
        }
        return format("%ssct2_%s%s_%s%s_%s_%s.txt", ctx.betaRelease() ? "x" : "", exportName, ctx.packageTypeTag(), ctx.isDailyBuild() ? RF2Constants.DELTA : RF2Constants.SNAPSHOT, langPostfix, ctx.productNamespace(), ctx.effectiveTime());
    }

    private String getRefsetFilename(ManifestFilenameContext ctx, String refsetExportName, String languageCode, String fieldTypes) {
        String prefix = "der2";
        if ("OWLExpression".equals(refsetExportName)) {
            prefix = "sct2";
        }
        String exportName = getContentSubTypeSummary(ctx, refsetExportName);
        if (ctx.isDerivative()) {
            return format("%s%s_%sRefset%s_%s%s%s%s_%s_%s.txt", ctx.betaRelease() ? "x" : "", prefix, fieldTypes, ctx.packageTypeTag(), ctx.productNamespace(), exportName, ctx.isDailyBuild() ? RF2Constants.DELTA : RF2Constants.SNAPSHOT, languageCode, RF2Constants.INT, ctx.effectiveTime());
        }
        return format("%s%s_%sRefset%s_%s%s%s_%s_%s.txt", ctx.betaRelease() ? "x" : "", prefix, fieldTypes, ctx.packageTypeTag(), exportName, ctx.isDailyBuild() ? RF2Constants.DELTA : RF2Constants.SNAPSHOT, languageCode, ctx.productNamespace(), ctx.effectiveTime());
    }

    /**
     * The refset name used in the file's content sub type. Code systems on the current naming convention use the renamed
     * refset files, e.g. {@code AssociationReference} becomes {@code Association} and {@code 12345SimpleRefset} becomes
     * {@code 12345Simple}; code systems on the legacy convention keep the name unchanged.
     */
    private static String getContentSubTypeSummary(ManifestFilenameContext ctx, String exportName) {
        if (ctx.namingConvention() == NamingConvention.CURRENT) {
            return NamingConventions.convertContentSubTypeSummary(exportName, NamingConvention.CURRENT);
        }
        return exportName;
    }

    private record ManifestFilenameContext(String effectiveTime, String productNamespace, boolean betaRelease, boolean isDailyBuild, boolean isDerivative,
                                           NamingConvention namingConvention, String packageTypeTag) {
    }

    private record RefsetAdditionParams(
            String branchPath,
            ManifestFilenameContext filenameContext,
            Set<String> refsetsWithMissingExportConfiguration,
            List<String> moduleIds,
            boolean packagingSimpleRefsetsIndividually,
            Set<String> includedExternalSimpleRefsetIds
    ) {
    }

    private record RefsetGenerationContext(
            String branchPath,
            ReleaseManifestFolder snapshotFolder,
            ManifestFilenameContext filenameContext,
            Set<String> refsetsWithMissingExportConfiguration,
            ReleaseManifestFolder refsetFolder,
            List<String> moduleIds,
            boolean packagingSimpleRefsetsIndividually,
            Set<String> includedExternalSimpleRefsetIds
    ) {
    }

    private record InitialManifest(ReleaseManifest manifest, ReleaseManifestFolder rootFolder, ReleaseManifestFolder contentFolder, ReleaseManifestFolder terminologyFolder) {
    }
}
