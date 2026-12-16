/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.anonymization;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oie.messageinspector.shared.AnonymizationProfile;
import com.oie.messageinspector.shared.AnonymizationProfile.FieldRule;
import com.oie.messageinspector.shared.AnonymizationProfile.TypeRule;
import com.oie.messageinspector.shared.HL7SegmentDefs;

/**
 * The built-in profile, JSON conversion and validation of anonymization profiles.
 * Has no OIE dependencies, so it can be used in tests.
 */
public final class AnonymizationProfiles {

    public static final String DEFAULT_PROFILE_ID = "default";
    private static final String DEFAULT_PROFILE_RESOURCE = "/anonymization-default-profile.json";

    private static final int MAX_NAME = 100;
    private static final int MAX_DESCRIPTION = 1000;
    private static final int MAX_RULES = 1000;
    private static final Pattern ID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern DATA_TYPE = Pattern.compile("^[A-Z][A-Z0-9]{1,4}$");

    public static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static volatile AnonymizationProfile builtIn;

    private AnonymizationProfiles() {}

    /** The read-only default profile shipped with the plugin (a fresh copy on every call). */
    public static AnonymizationProfile defaultProfile() {
        AnonymizationProfile p = builtIn;
        if (p == null) {
            synchronized (AnonymizationProfiles.class) {
                if (builtIn == null) builtIn = loadDefault();
                p = builtIn;
            }
        }
        return copy(p);
    }

    private static AnonymizationProfile loadDefault() {
        try (InputStream in = AnonymizationProfiles.class.getResourceAsStream(DEFAULT_PROFILE_RESOURCE)) {
            if (in == null) throw new IllegalStateException("Missing " + DEFAULT_PROFILE_RESOURCE);
            AnonymizationProfile p = MAPPER.readValue(in, AnonymizationProfile.class);
            p.setId(DEFAULT_PROFILE_ID);
            p.setBuiltIn(true);
            return p;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load the default anonymization profile: " + e.getMessage(), e);
        }
    }

    public static AnonymizationProfile copy(AnonymizationProfile p) {
        try {
            return MAPPER.readValue(MAPPER.writeValueAsString(p), AnonymizationProfile.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static AnonymizationProfile fromJson(String json) {
        try {
            return MAPPER.readValue(json, AnonymizationProfile.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid anonymization profile: " + e.getOriginalMessage());
        }
    }

    public static List<AnonymizationProfile> listFromJson(String json) {
        if (json == null || json.trim().isEmpty()) return new ArrayList<>();
        try {
            List<AnonymizationProfile> list = MAPPER.readValue(json, new TypeReference<List<AnonymizationProfile>>() {});
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            throw new IllegalStateException("Stored anonymization profiles are not readable: " + e.getMessage(), e);
        }
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Checks a profile and normalizes its rules (upper case, SEG-F.C.S paths, no blank entries).
     *
     * @throws IllegalArgumentException with a user-facing message if the profile is not valid
     */
    public static AnonymizationProfile validate(AnonymizationProfile p, boolean requireId) {
        if (p == null) throw new IllegalArgumentException("No profile given");
        if (requireId) {
            if (p.getId() == null || !ID.matcher(p.getId()).matches()) {
                throw new IllegalArgumentException("Profile id must be 1-64 lower-case letters, digits or hyphens");
            }
        }
        String name = p.getName() != null ? p.getName().trim() : "";
        if (name.isEmpty()) throw new IllegalArgumentException("Profile name is required");
        if (name.length() > MAX_NAME) throw new IllegalArgumentException("Profile name is longer than " + MAX_NAME + " characters");
        p.setName(name);
        if (p.getDescription() != null) {
            String d = p.getDescription().trim();
            if (d.length() > MAX_DESCRIPTION) {
                throw new IllegalArgumentException("Description is longer than " + MAX_DESCRIPTION + " characters");
            }
            p.setDescription(d.isEmpty() ? null : d);
        }
        if (p.getTypeRules().size() + p.getFieldRules().size() > MAX_RULES) {
            throw new IllegalArgumentException("A profile can have at most " + MAX_RULES + " rules");
        }

        List<TypeRule> types = new ArrayList<>();
        Set<String> seenTypes = new HashSet<>();
        for (TypeRule tr : p.getTypeRules()) {
            if (tr == null || tr.getDataType() == null || tr.getDataType().trim().isEmpty()) continue;
            String t = tr.getDataType().trim().toUpperCase(Locale.ROOT);
            if (!DATA_TYPE.matcher(t).matches()) throw new IllegalArgumentException("Invalid data type: " + tr.getDataType());
            if (tr.getAction() == null) throw new IllegalArgumentException("Type rule " + t + " has no action");
            if (!seenTypes.add(t)) throw new IllegalArgumentException("Data type " + t + " has more than one rule");
            types.add(new TypeRule(t, tr.getAction()));
        }
        p.setTypeRules(types);

        List<FieldRule> fields = new ArrayList<>();
        for (FieldRule fr : p.getFieldRules()) {
            if (fr == null || fr.getPath() == null || fr.getPath().trim().isEmpty()) continue;
            HL7Anonymizer.RulePath path = HL7Anonymizer.RulePath.parse(fr.getPath());
            if (path == null) {
                throw new IllegalArgumentException("Invalid field path: " + fr.getPath() + " (expected e.g. PID-5, PID-3.1 or OBX-5.5.1)");
            }
            if (fr.getAction() == null) throw new IllegalArgumentException("Field rule " + fr.getPath() + " has no action");
            FieldRule out = new FieldRule(path.normalized(), fr.getAction());
            if (fr.getWhen() != null && !fr.getWhen().trim().isEmpty()) {
                HL7Anonymizer.RulePath when = HL7Anonymizer.RulePath.parse(fr.getWhen());
                if (when == null || when.component > 0) {
                    throw new IllegalArgumentException("Invalid condition field for " + out.getPath() + ": " + fr.getWhen() + " (expected e.g. OBX-2)");
                }
                if (!when.segment.equals(path.segment)) {
                    throw new IllegalArgumentException("Condition for " + out.getPath() + " must use a field of segment " + path.segment);
                }
                out.setWhen(when.normalized());
                List<String> values = new ArrayList<>();
                if (fr.getWhenValues() != null) {
                    for (String v : fr.getWhenValues()) {
                        if (v != null && !v.trim().isEmpty()) values.add(v.trim());
                    }
                }
                out.setWhenValues(values.isEmpty() ? null : values);
            }
            fields.add(out);
        }
        p.setFieldRules(fields);
        return p;
    }

    /** Adds the field names from the HL7 reference data to the field rules, for display. */
    public static AnonymizationProfile withLabels(AnonymizationProfile p) {
        for (FieldRule fr : p.getFieldRules()) {
            HL7Anonymizer.RulePath path = HL7Anonymizer.RulePath.parse(fr.getPath());
            if (path == null) continue;
            HL7SegmentDefs.FieldDef def = HL7SegmentDefs.findFieldDef(null, path.segment, path.field);
            if (def == null || def.name == null) continue;
            String label = def.name;
            if (path.component > 0 && def.dataType != null) {
                List<HL7SegmentDefs.ComponentDef> comps = HL7SegmentDefs.getComponentDefs("2.9", def.dataType);
                if (comps != null) {
                    for (HL7SegmentDefs.ComponentDef c : comps) {
                        if (c.seq == path.component && c.name != null) {
                            label = label + " › " + c.name;
                            break;
                        }
                    }
                }
            }
            fr.setLabel(label);
        }
        return p;
    }
}
