/*
 * SPDX-License-Identifier: MPL-2.0
 * Copyright (c) 2026 Getinge IT Solutions GmbH
 */
package com.oie.messageinspector.server;

import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;

import com.mirth.connect.client.core.ClientException;
import com.mirth.connect.client.core.Operation.ExecuteType;
import com.mirth.connect.client.core.api.BaseServletInterface;
import com.mirth.connect.client.core.api.MirthOperation;

import com.oie.messageinspector.shared.InspectorParseResult;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Path("/extensions/message-inspector")
@Tag(name = "Message Inspector")
@Produces(MediaType.APPLICATION_JSON)
public interface InspectorServletInterface extends BaseServletInterface {

    @GET
    @Path("/check")
    @Operation(summary = "Check access to the Message Inspector")
    @MirthOperation(
            name = "checkAccess",
            display = "Check Access",
            permission = MessageInspectorServicePlugin.PERMISSION_ACCESS,
            type = ExecuteType.SYNC,
            auditable = false,
            abortable = false)
    void checkAccess() throws ClientException;

    @POST
    @Path("/parse")
    @Consumes(MediaType.TEXT_PLAIN)
    @MirthOperation(
            name = "accessInspector",
            display = "Parse HL7 Message",
            permission = MessageInspectorServicePlugin.PERMISSION_ACCESS,
            type = ExecuteType.ASYNC,
            auditable = false,
            abortable = false)
    InspectorParseResult parseMessage(String hl7Message) throws ClientException;

    /** Returns the JSON document {text, sourceVersion} as text/plain, like the anonymization endpoints. */
    @GET
    @Path("/field-description")
    @Produces(MediaType.TEXT_PLAIN)
    @MirthOperation(
            name = "getFieldDescription",
            display = "Get Field Description",
            permission = MessageInspectorServicePlugin.PERMISSION_ACCESS,
            type = ExecuteType.ASYNC,
            auditable = false,
            abortable = false)
    String getFieldDescription(
            @QueryParam("version") String version,
            @QueryParam("segment") String segment,
            @QueryParam("field") int field) throws ClientException;

    // ------------------------------------------------------------------
    //  Anonymization. Bodies and responses are JSON documents sent as
    //  text/plain, so OIE's XStream serializer does not rewrite them.
    // ------------------------------------------------------------------

    @POST
    @Path("/anonymize")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.TEXT_PLAIN)
    @Operation(summary = "Anonymize an HL7v2 message with a profile. Body: {\"message\": \"...\", \"profileId\": \"...\"} "
            + "or {\"message\": \"...\", \"profile\": {...}}")
    @MirthOperation(
            name = "anonymizeMessage",
            display = "Anonymize HL7 Message",
            permission = MessageInspectorServicePlugin.PERMISSION_ACCESS,
            type = ExecuteType.ASYNC,
            auditable = false,
            abortable = false)
    String anonymizeMessage(String requestJson) throws ClientException;

    @GET
    @Path("/anonymization/profiles")
    @Produces(MediaType.TEXT_PLAIN)
    @Operation(summary = "List the anonymization profiles (built-in default first)")
    @MirthOperation(
            name = "getAnonymizationProfiles",
            display = "Get Anonymization Profiles",
            permission = MessageInspectorServicePlugin.PERMISSION_ACCESS,
            type = ExecuteType.ASYNC,
            auditable = false,
            abortable = false)
    String getAnonymizationProfiles() throws ClientException;

    @GET
    @Path("/anonymization/can-manage")
    @Operation(summary = "Check whether the user may change anonymization profiles")
    @MirthOperation(
            name = "checkManageAnonymizationProfiles",
            display = "Check Manage Anonymization Profiles",
            permission = MessageInspectorServicePlugin.PERMISSION_MANAGE_PROFILES,
            type = ExecuteType.SYNC,
            auditable = false,
            abortable = false)
    void checkManageAnonymizationProfiles() throws ClientException;

    @POST
    @Path("/anonymization/profiles")
    @Consumes(MediaType.TEXT_PLAIN)
    @Produces(MediaType.TEXT_PLAIN)
    @Operation(summary = "Create (no id) or update an anonymization profile")
    @MirthOperation(
            name = "saveAnonymizationProfile",
            display = "Save Anonymization Profile",
            permission = MessageInspectorServicePlugin.PERMISSION_MANAGE_PROFILES,
            type = ExecuteType.SYNC,
            auditable = true,
            abortable = false)
    String saveAnonymizationProfile(String profileJson) throws ClientException;

    @DELETE
    @Path("/anonymization/profiles/{profileId}")
    @Operation(summary = "Delete an anonymization profile")
    @MirthOperation(
            name = "deleteAnonymizationProfile",
            display = "Delete Anonymization Profile",
            permission = MessageInspectorServicePlugin.PERMISSION_MANAGE_PROFILES,
            type = ExecuteType.SYNC,
            auditable = true,
            abortable = false)
    void deleteAnonymizationProfile(@PathParam("profileId") String profileId) throws ClientException;
}
