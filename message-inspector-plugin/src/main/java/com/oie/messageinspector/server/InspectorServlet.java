/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.server;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.SecurityContext;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.fasterxml.jackson.databind.JsonNode;
import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.server.api.MirthServlet;

import com.oie.messageinspector.anonymization.AnonymizationProfiles;
import com.oie.messageinspector.anonymization.HL7Anonymizer;
import com.oie.messageinspector.shared.AnonymizationProfile;
import com.oie.messageinspector.shared.HL7FieldDescriptions;
import com.oie.messageinspector.shared.InspectorParseResult;

public class InspectorServlet extends MirthServlet implements InspectorServletInterface {

    private static final Logger logger = LogManager.getLogger(InspectorServlet.class);

    public InspectorServlet(@Context HttpServletRequest request, @Context SecurityContext sc) {
        super(request, sc, MessageInspectorServicePlugin.PLUGIN_NAME);
    }

    @Override
    public void checkAccess() {
    }

    @Override
    public String getFieldDescription(String version, String segment, int field) throws ClientException {
        HL7FieldDescriptions.Description desc = HL7FieldDescriptions.find(version, segment, field);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("text", desc != null ? desc.text : null);
        out.put("sourceVersion", desc != null ? desc.sourceVersion : null);
        return AnonymizationProfiles.toJson(out);
    }

    @Override
    public InspectorParseResult parseMessage(String hl7Message) throws ClientException {
        if (hl7Message == null || hl7Message.trim().isEmpty()) {
            throw new ClientException("Message body is empty");
        }
        try {
            return InspectorParseEngine.parse(hl7Message);
        } catch (IllegalArgumentException e) {
            // Input validation messages are already user-facing
            throw new ClientException(e.getMessage());
        } catch (Exception e) {
            throw new ClientException("Failed to parse HL7 message: " + e.getMessage());
        }
    }

    @Override
    public String anonymizeMessage(String requestJson) throws ClientException {
        try {
            JsonNode request = requestJson != null && !requestJson.trim().isEmpty()
                    ? AnonymizationProfiles.MAPPER.readTree(requestJson) : null;
            if (request == null || !request.isObject()) {
                throw new IllegalArgumentException("Expected a JSON object with \"message\" and \"profileId\" or \"profile\"");
            }
            String message = request.path("message").asText("");

            AnonymizationProfile profile;
            if (request.hasNonNull("profile")) {
                // Lets users try out unsaved changes; validated like a stored profile.
                profile = AnonymizationProfiles.MAPPER.treeToValue(request.get("profile"), AnonymizationProfile.class);
                AnonymizationProfiles.validate(profile, false);
            } else {
                profile = AnonymizationProfileStore.get(request.path("profileId").asText(null));
            }

            HL7Anonymizer.Result result = HL7Anonymizer.anonymize(message, profile);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("message", result.getMessage());
            out.put("replacedValues", result.getReplacedValues());
            out.put("changedFields", result.getChangedFields());
            out.put("warnings", result.getWarnings());
            return AnonymizationProfiles.toJson(out);
        } catch (IllegalArgumentException e) {
            throw new ClientException(e.getMessage());
        } catch (Exception e) {
            // Do not echo message content: it may contain patient data
            logger.warn("Anonymization failed: {}", e.getClass().getSimpleName());
            throw new ClientException("Failed to anonymize the message: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public String getAnonymizationProfiles() throws ClientException {
        try {
            return AnonymizationProfiles.toJson(AnonymizationProfileStore.list());
        } catch (Exception e) {
            throw new ClientException("Failed to load anonymization profiles: " + e.getMessage());
        }
    }

    @Override
    public void checkManageAnonymizationProfiles() {
    }

    @Override
    public String saveAnonymizationProfile(String profileJson) throws ClientException {
        try {
            AnonymizationProfile profile = AnonymizationProfiles.fromJson(profileJson);
            return AnonymizationProfiles.toJson(AnonymizationProfileStore.save(profile));
        } catch (IllegalArgumentException e) {
            throw new ClientException(e.getMessage());
        } catch (Exception e) {
            throw new ClientException("Failed to save the anonymization profile: " + e.getMessage());
        }
    }

    @Override
    public void deleteAnonymizationProfile(String profileId) throws ClientException {
        try {
            AnonymizationProfileStore.delete(profileId);
        } catch (IllegalArgumentException e) {
            throw new ClientException(e.getMessage());
        } catch (Exception e) {
            throw new ClientException("Failed to delete the anonymization profile: " + e.getMessage());
        }
    }
}
