/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.shared;

import java.io.File;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class HL7FieldDescriptions {

    private static final Logger logger = LogManager.getLogger(HL7FieldDescriptions.class);

    private static volatile Map<String, Map<String, Map<String, String>>> versionData = Collections.emptyMap();
    /** Texts that are the same in all versions that describe the field. */
    private static volatile Map<String, Map<String, String>> starData = Collections.emptyMap();
    /** Version, segment, field: the version whose text to use for a field without its own. */
    private static volatile Map<String, Map<String, Map<String, String>>> fallbackData = Collections.emptyMap();
    private static volatile boolean loaded = false;

    private HL7FieldDescriptions() {}

    /** Description text of a field and, if it was borrowed, the version it comes from. */
    public static final class Description {
        public final String text;
        /** Null if the text belongs to the requested version. */
        public final String sourceVersion;

        private Description(String text, String sourceVersion) {
            this.text = text;
            this.sourceVersion = sourceVersion;
        }
    }

    /**
     * Finds the description of a field. The reference data has no texts before v2.5 and a few gaps
     * later on; those fields get the text of the nearest version that describes the same field.
     * Senders also fill fields that their version does not define (e.g. PV1-53 in a v2.5 message);
     * those get the text of the nearest version that defines the field.
     */
    public static Description find(String version, String segCode, int fieldNum) {
        if (version == null || version.isBlank() || segCode == null) return null;
        ensureLoaded();
        if (HL7SegmentDefs.getFieldDef(version, segCode, fieldNum) != null) {
            return findDefined(version, segCode, fieldNum);
        }
        for (String v : HL7SegmentDefs.versionsNearestFirst(version)) {
            if (HL7SegmentDefs.getFieldDef(v, segCode, fieldNum) == null) continue;
            Description d = findDefined(v, segCode, fieldNum);
            if (d != null) return d.sourceVersion != null ? d : new Description(d.text, v);
        }
        return null;
    }

    /**
     * Description of a field that the version defines. Null without a text of its own or a fallback
     * entry: other versions then use the number for a different field.
     */
    private static Description findDefined(String version, String segCode, int fieldNum) {
        String fieldKey = String.valueOf(fieldNum);
        String common = textOf(starData, segCode, fieldKey);

        String ownVersion = resolveVersion(versionData, version);
        if (ownVersion != null) {
            String text = common != null ? common : textOf(versionData.get(ownVersion), segCode, fieldKey);
            if (text != null) return new Description(text, null);
        }

        String fallbackVersion = resolveVersion(fallbackData, version);
        if (fallbackVersion != null) {
            String source = textOf(fallbackData.get(fallbackVersion), segCode, fieldKey);
            if (source != null) {
                String text = common != null ? common : textOf(versionData.get(source), segCode, fieldKey);
                if (text != null) return new Description(text, source);
            }
        }
        return null;
    }

    private static String textOf(Map<String, Map<String, String>> segments, String segCode, String fieldKey) {
        Map<String, String> fields = segments != null ? segments.get(segCode) : null;
        return fields != null ? fields.get(fieldKey) : null;
    }

    /** The version itself or its base version (v2.5 for v2.5.2), whichever the data has. */
    private static String resolveVersion(Map<String, ?> data, String version) {
        if (data.containsKey(version)) return version;
        int dot = version.lastIndexOf('.');
        String base = dot > 0 ? version.substring(0, dot) : version;
        return data.containsKey(base) ? base : null;
    }

    private static synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;

        Map<String, Map<String, Map<String, String>>> versions = new HashMap<>();
        Map<String, Map<String, Map<String, String>>> fallback = new HashMap<>();
        Map<String, Map<String, String>> star = Collections.emptyMap();

        try {
            JsonNode root = readJson();
            if (root == null) return;

            Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String key = entry.getKey();
                if ("_fallback".equals(key)) {
                    Iterator<Map.Entry<String, JsonNode>> versionIter = entry.getValue().fields();
                    while (versionIter.hasNext()) {
                        Map.Entry<String, JsonNode> versionEntry = versionIter.next();
                        fallback.put(versionEntry.getKey(), parseSegments(versionEntry.getValue()));
                    }
                }
                if (key.startsWith("_")) continue;

                Map<String, Map<String, String>> segMap = parseSegments(entry.getValue());
                if ("*".equals(key)) {
                    star = segMap;
                } else {
                    versions.put(key, segMap);
                }
            }
            logger.info("Loaded HL7 field descriptions for {} versions ({} in '*')",
                    versions.size(), star.size());
        } catch (Exception e) {
            logger.error("Failed to load HL7 field descriptions: {}", e.getMessage(), e);
        }

        versionData = Collections.unmodifiableMap(versions);
        starData = star;
        fallbackData = Collections.unmodifiableMap(fallback);
    }

    private static Map<String, Map<String, String>> parseSegments(JsonNode node) {
        Map<String, Map<String, String>> result = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> iter = node.fields();
        while (iter.hasNext()) {
            Map.Entry<String, JsonNode> entry = iter.next();
            Map<String, String> fields = new HashMap<>();
            Iterator<Map.Entry<String, JsonNode>> fIter = entry.getValue().fields();
            while (fIter.hasNext()) {
                Map.Entry<String, JsonNode> fEntry = fIter.next();
                fields.put(fEntry.getKey(), fEntry.getValue().asText());
            }
            result.put(entry.getKey(), Collections.unmodifiableMap(fields));
        }
        return Collections.unmodifiableMap(result);
    }

    private static JsonNode readJson() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        File externalFile = findExternalFile();
        if (externalFile != null && externalFile.exists()) {
            logger.info("Loading HL7 field descriptions from: {}", externalFile.getAbsolutePath());
            return mapper.readTree(externalFile);
        }

        try (InputStream is = HL7FieldDescriptions.class.getResourceAsStream("/hl7-field-descriptions.json")) {
            if (is != null) {
                logger.info("Loading HL7 field descriptions from classpath resource");
                return mapper.readTree(is);
            }
        }

        logger.warn("No hl7-field-descriptions.json found");
        return null;
    }

    private static File findExternalFile() {
        try {
            File jarFile = new File(HL7FieldDescriptions.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return new File(jarFile.getParentFile(), "hl7-field-descriptions.json");
        } catch (Exception e) {
            return null;
        }
    }
}
