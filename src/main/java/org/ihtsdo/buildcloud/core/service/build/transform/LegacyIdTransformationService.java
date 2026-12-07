package org.ihtsdo.buildcloud.core.service.build.transform;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.ihtsdo.buildcloud.core.dao.BuildDAO;
import org.ihtsdo.buildcloud.core.dao.io.AsyncPipedStreamBean;
import org.ihtsdo.buildcloud.core.entity.Build;
import org.ihtsdo.buildcloud.core.service.build.RF2Constants;
import org.ihtsdo.buildcloud.core.service.identifier.client.IdServiceRestClient;
import org.ihtsdo.buildcloud.core.service.identifier.client.SchemeIdType;
import org.ihtsdo.otf.rest.client.RestClientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class LegacyIdTransformationService {

	private static final Logger LOGGER = LoggerFactory.getLogger(LegacyIdTransformationService.class);

	private static final String TAB = "\t";
	private static final String CORE_MODULE_ID = "900000000000207008";
	//suppress the generation of SNOMED RT as it is deprecated from the international 20170731 release onwards.
	private static final boolean SUPPRESS_SNOMED_ID = true;

	@Autowired
	private UUIDGenerator uuidGenerator;
	@Autowired
	private BuildDAO buildDAO;
	
	/**
	 * @param simpleRefsetMapDelta the name of the build's transformed simple map delta file, which the legacy ids are added to
	 */
	public void transformLegacyIds(final Map<String,Collection<Long>> moduleIdAndNewConceptsMap, final Build build, final IdServiceRestClient idRestClient,
			final String simpleRefsetMapDelta) throws TransformationException {
		List<Long> conceptIds = new ArrayList<>();
		moduleIdAndNewConceptsMap.values().forEach(conceptIds::addAll);
		LOGGER.info("Total new concepts:" + conceptIds.size());

		Map<Long,UUID> sctIdAndUuidMap;
		try {
			sctIdAndUuidMap = idRestClient.getUuidsForSctIds(conceptIds);
		} catch (RestClientException e) {
			throw new TransformationException("Failed to get uuids for sctids", e);
		}

		List<UUID> uuids = new ArrayList<>(sctIdAndUuidMap.values());
		LOGGER.info("Start CTV3ID generation");
		Map<UUID, String> uuidCtv3IdMap = getOrCreateSchemeIds(idRestClient, uuids, SchemeIdType.CTV3ID, build, "Failed to generate CTV3 IDs");
		LOGGER.info("Created ctv3Ids for new concept ids found: " + uuidCtv3IdMap.size());
		Map<UUID, String> uuidAndSnomedIdMap = new HashMap<>();
		if (!SUPPRESS_SNOMED_ID) {
			uuidAndSnomedIdMap = getOrCreateSchemeIds(idRestClient, uuids, SchemeIdType.SNOMEDID, build, "Failed to generate Snomed IDs");
			LOGGER.info("Generated SnomedIds:" + uuidAndSnomedIdMap.size());
		}

		final String effectiveDate = build.getConfiguration().getEffectiveTimeSnomedFormat();
		final String orignalTransformedDelta = simpleRefsetMapDelta.replace(RF2Constants.TXT_FILE_EXTENSION, ".tmp");
		//can't append to existing file using S3 so need to rename existing transformed file then write again along with additional data.
		buildDAO.renameTransformedFile(build, simpleRefsetMapDelta, orignalTransformedDelta, false);
		try (
				AsyncPipedStreamBean asyncPipedStreamBean = buildDAO.getTransformedFileOutputStream(build, simpleRefsetMapDelta);
				OutputStream outputStream = asyncPipedStreamBean.getOutputStream();
				BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(outputStream, RF2Constants.UTF_8))) {
			copyOriginalTransformedDelta(build, simpleRefsetMapDelta, orignalTransformedDelta, writer);
			//appending additional legacy data.
			for (final Map.Entry<String, Collection<Long>> moduleIdAndNewConcepts : moduleIdAndNewConceptsMap.entrySet()) {
				for (final Long sctId : moduleIdAndNewConcepts.getValue()) {
					UUID uuid = sctIdAndUuidMap.get(sctId);
					writeLegacyIdLines(writer, effectiveDate, sctId, uuid, uuidCtv3IdMap.get(uuid), uuidAndSnomedIdMap.get(uuid));
				}
			}
		} catch (final IOException e) {
			throw new TransformationException("Error occurred when transforming " + simpleRefsetMapDelta, e);
		}
	}

	private Map<UUID, String> getOrCreateSchemeIds(final IdServiceRestClient idRestClient, final List<UUID> uuids, final SchemeIdType schemeIdType,
			final Build build, final String errorMessage) throws TransformationException {
		try {
			return idRestClient.getOrCreateSchemeIds(uuids, schemeIdType, build.getUniqueId());
		} catch (RestClientException e) {
			throw new TransformationException(errorMessage, e);
		}
	}

	private void copyOriginalTransformedDelta(final Build build, final String simpleRefsetMapDelta, final String orignalTransformedDelta,
			final BufferedWriter writer) throws IOException, TransformationException {
		final InputStream inputStream = buildDAO.getTransformedFileAsInputStream(build, orignalTransformedDelta);
		if (inputStream == null) {
			LOGGER.warn("No existing transformed file found for " + simpleRefsetMapDelta);
			return;
		}
		try (final BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
			String line;
			while ((line = reader.readLine()) != null) {
				writer.write(line);
				writer.write(RF2Constants.LINE_ENDING);
			}
		} catch (final IOException e) {
			throw new TransformationException("Error occurred when reading original simple refset map delta transformed file:" + orignalTransformedDelta, e);
		}
	}

	private void writeLegacyIdLines(final BufferedWriter writer, final String effectiveDate, final Long sctId, final UUID uuid,
			final String ctv3Id, final String snomedId) throws IOException {
		//historical reason that the module id is always set to be the core module id since 2011
		writer.write(constructSimpleRefsetMapDeltaLine(uuidGenerator.uuid(), effectiveDate, CORE_MODULE_ID, RF2Constants.CTV3_ID_REFSET_ID, sctId, ctv3Id));
		writer.write(RF2Constants.LINE_ENDING);
		if (SUPPRESS_SNOMED_ID) {
			return;
		}
		if (snomedId != null && !snomedId.isEmpty()) {
			writer.write(constructSimpleRefsetMapDeltaLine(uuidGenerator.uuid(), effectiveDate, CORE_MODULE_ID, RF2Constants.SNOMED_ID_REFSET_ID, sctId, snomedId));
			writer.write(RF2Constants.LINE_ENDING);
		} else {
			LOGGER.warn("No SnomedID was generated for UUID:" + uuid);
		}
	}

	private String constructSimpleRefsetMapDeltaLine(final String componentId, final String effectiveDate, final String moduleId, final String refsetId, final Long sctId, final String mapTarget) {
        return componentId +
				TAB +
				effectiveDate +
				TAB +
				"1" +
				TAB +
				moduleId +
				TAB +
				refsetId +
				TAB +
				(sctId != null ? sctId.toString() : RF2Constants.NULL_STRING) +
				TAB +
				mapTarget;
	}
}
