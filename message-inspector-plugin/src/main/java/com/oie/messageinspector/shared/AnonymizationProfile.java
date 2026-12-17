/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.shared;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A set of rules that decides which HL7v2 values the anonymizer replaces and how.
 *
 * <p>Type rules apply to every field of a data type (e.g. all XPN fields in any segment).
 * Field rules name a field, component or subcomponent directly and take precedence over
 * type rules for that field; the action {@link Action#KEEP} exempts a field from its type rule.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class AnonymizationProfile {

    /** What happens to a matched value. */
    public enum Action {
        /** Pick the action from the data type (names, addresses, phones, dates, identifiers). */
        AUTO,
        /** Leave the value unchanged (exemption from a type rule). */
        KEEP,
        /** Random replacement that keeps length and character classes, same input gives same output. */
        PSEUDONYM,
        /** Replace person/organization name parts with placeholder names. */
        NAME,
        /** Replace street, city and postal code; keep state, country and address type. */
        ADDRESS,
        /** Replace phone numbers and e-mail addresses; keep use and equipment codes. */
        PHONE,
        /** Keep only the year: month and day become 01, the time becomes 00. */
        DATE,
        /** Replace the whole field with a fixed marker text. */
        TEXT,
        /** Empty the value. */
        CLEAR
    }

    private String id;
    private String name;
    private String description;
    private boolean builtIn;
    private List<TypeRule> typeRules = new ArrayList<>();
    private List<FieldRule> fieldRules = new ArrayList<>();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public boolean isBuiltIn() { return builtIn; }
    public void setBuiltIn(boolean builtIn) { this.builtIn = builtIn; }

    public List<TypeRule> getTypeRules() { return typeRules; }
    public void setTypeRules(List<TypeRule> typeRules) { this.typeRules = typeRules != null ? typeRules : new ArrayList<>(); }

    public List<FieldRule> getFieldRules() { return fieldRules; }
    public void setFieldRules(List<FieldRule> fieldRules) { this.fieldRules = fieldRules != null ? fieldRules : new ArrayList<>(); }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TypeRule {
        private String dataType;
        private Action action;

        public TypeRule() {}

        public TypeRule(String dataType, Action action) {
            this.dataType = dataType;
            this.action = action;
        }

        public String getDataType() { return dataType; }
        public void setDataType(String dataType) { this.dataType = dataType; }

        public Action getAction() { return action; }
        public void setAction(Action action) { this.action = action; }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FieldRule {
        private String path;
        private Action action;
        private String when;
        private List<String> whenValues;
        private String label;

        public FieldRule() {}

        public FieldRule(String path, Action action) {
            this.path = path;
            this.action = action;
        }

        /** SEG-F, SEG-F.C or SEG-F.C.S, e.g. PID-5 or OBX-5.5. */
        public String getPath() { return path; }
        public void setPath(String path) { this.path = path; }

        public Action getAction() { return action; }
        public void setAction(Action action) { this.action = action; }

        /** Optional condition: a field of the same segment, e.g. OBX-2. */
        public String getWhen() { return when; }
        public void setWhen(String when) { this.when = when; }

        /** Values (first component, case-insensitive) of {@link #getWhen()} that make the rule apply. */
        public List<String> getWhenValues() { return whenValues; }
        public void setWhenValues(List<String> whenValues) { this.whenValues = whenValues; }

        /** Field name from the HL7 reference data, filled in by the server for display only. */
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
    }
}
