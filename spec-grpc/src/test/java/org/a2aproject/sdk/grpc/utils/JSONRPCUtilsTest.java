package org.a2aproject.sdk.grpc.utils;

import static org.a2aproject.sdk.grpc.utils.JSONRPCUtils.ERROR_MESSAGE;
import static org.a2aproject.sdk.spec.A2AMethods.CANCEL_TASK_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.GET_TASK_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.LIST_TASK_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SEND_MESSAGE_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SEND_STREAMING_MESSAGE_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD;
import static org.a2aproject.sdk.spec.A2AMethods.SUBSCRIBE_TO_TASK_METHOD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import com.google.protobuf.util.JsonFormat;
import java.util.List;
import org.a2aproject.sdk.grpc.SendMessageResponse;
import org.a2aproject.sdk.grpc.StreamResponse;
import org.a2aproject.sdk.jsonrpc.common.json.InvalidParamsJsonMappingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonMappingException;
import org.a2aproject.sdk.jsonrpc.common.json.JsonProcessingException;
import org.a2aproject.sdk.jsonrpc.common.wrappers.A2ARequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.CreateTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.CreateTaskPushNotificationConfigResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetExtendedAgentCardRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskPushNotificationConfigRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskPushNotificationConfigResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.GetTaskResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResponse;
import org.a2aproject.sdk.jsonrpc.common.wrappers.ListTasksResult;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendMessageRequest;
import org.a2aproject.sdk.jsonrpc.common.wrappers.SendStreamingMessageRequest;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.InvalidParamsError;
import org.a2aproject.sdk.spec.JSONParseError;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.MessageSendParams;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskNotFoundError;
import org.a2aproject.sdk.spec.TaskPushNotificationConfig;
import org.a2aproject.sdk.spec.TaskState;
import org.a2aproject.sdk.spec.TaskStatus;
import org.a2aproject.sdk.spec.TextPart;
import org.a2aproject.sdk.spec.util.ErrorDetail;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class JSONRPCUtilsTest {

    @Test
    public void testListTasksResponseOmitsEmptyArtifacts() {
        Task task = Task.builder()
                .id("task-without-artifacts")
                .contextId("context")
                .status(new TaskStatus(TaskState.TASK_STATE_COMPLETED))
                .build();
        ListTasksResult result = new ListTasksResult(List.of(task));

        String json = JSONRPCUtils.toJsonRPCListTasksResultResponse("request-1",
                ProtoUtils.ToProto.listTasksResult(result));

        JsonObject listedTask = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("result").getAsJsonArray("tasks").get(0).getAsJsonObject();
        assertFalse(listedTask.has("artifacts"));
    }

    @Test
    public void testSendMessage_WithExplicitNulls_RoundTrips() throws JsonProcessingException {
        String json = """
                {
                  "jsonrpc": "2.0",
                  "id": "null-message",
                  "method": "SendMessage",
                  "params": {
                    "message": {
                      "messageId": "message-null",
                      "role": "ROLE_USER",
                      "parts": [{
                        "data": {"attributeId": null, "source": "ID"},
                        "metadata": {"partOptional": null}
                      }],
                      "metadata": {"messageOptional": null}
                    },
                    "metadata": {"requestOptional": null}
                  }
                }
                """;

        SendMessageRequest request = assertInstanceOf(SendMessageRequest.class, JSONRPCUtils.parseRequestBody(json, null));
        MessageSendParams params = request.getParams();
        DataPart part = assertInstanceOf(DataPart.class, params.message().parts().get(0));
        Map<?, ?> data = assertInstanceOf(Map.class, part.data());
        assertTrue(data.containsKey("attributeId"));
        assertNull(data.get("attributeId"));
        assertEquals("ID", data.get("source"));
        assertEquals(Collections.singletonMap("partOptional", null), part.metadata());
        assertEquals(Collections.singletonMap("messageOptional", null), params.message().metadata());
        assertEquals(Collections.singletonMap("requestOptional", null), params.metadata());

        String serialized = JSONRPCUtils.toJsonRPCRequest(assertInstanceOf(String.class, request.getId()), SEND_MESSAGE_METHOD,
                ProtoUtils.ToProto.sendMessageRequest(params));
        SendMessageRequest roundTripped = assertInstanceOf(SendMessageRequest.class,
                JSONRPCUtils.parseRequestBody(serialized, null));
        assertEquals(params, roundTripped.getParams());
    }

    @Test
    public void testGetTask_WithNestedNulls_RoundTrips() throws JsonProcessingException {
        String json = """
                {
                  "jsonrpc": "2.0",
                  "id": "null-task",
                  "result": {
                    "id": "task-null",
                    "contextId": "context-null",
                    "status": {
                      "state": "TASK_STATE_COMPLETED",
                      "timestamp": "2026-09-21T00:00:00Z"
                    },
                    "history": [{
                      "messageId": "message-null",
                      "role": "ROLE_AGENT",
                      "parts": [{
                        "data": {
                          "nested": {"optional": null},
                          "items": [null, {"optional": null}, {}, []]
                        },
                        "metadata": {"partOptional": null}
                      }],
                      "metadata": {"messageOptional": null}
                    }],
                    "metadata": {"taskOptional": null}
                  }
                }
                """;

        GetTaskResponse response = assertInstanceOf(GetTaskResponse.class, JSONRPCUtils.parseResponseBody(json, GET_TASK_METHOD));
        Task task = response.getResult();
        assertNotNull(task);
        assertEquals(Collections.singletonMap("taskOptional", null), task.metadata());
        DataPart part = assertInstanceOf(DataPart.class, task.history().get(0).parts().get(0));
        Map<?, ?> data = assertInstanceOf(Map.class, part.data());
        assertEquals(Collections.singletonMap("optional", null), data.get("nested"));
        assertEquals(Collections.singletonMap("partOptional", null), part.metadata());
        assertEquals(Collections.singletonMap("messageOptional", null), task.history().get(0).metadata());

        String serialized = JSONRPCUtils.toJsonRPCResultResponse(response.getId(), ProtoUtils.ToProto.task(task));
        GetTaskResponse roundTripped = assertInstanceOf(GetTaskResponse.class,
                JSONRPCUtils.parseResponseBody(serialized, GET_TASK_METHOD));
        assertEquals(task, roundTripped.getResult());
    }

    @Test
    public void testListTasksResponse_PageSizeLargerThanReturnedTasks() throws JsonProcessingException {
        String json = """
                {
                  "jsonrpc": "2.0",
                  "id": "1",
                  "result": {
                    "tasks": [{
                      "id": "task-1",
                      "contextId": "context-1",
                      "status": {
                        "state": "TASK_STATE_COMPLETED"
                      }
                    }],
                    "nextPageToken": "",
                    "pageSize": 10,
                    "totalSize": 1
                  }
                }
                """;

        ListTasksResponse response = assertInstanceOf(ListTasksResponse.class,
                JSONRPCUtils.parseResponseBody(json, LIST_TASK_METHOD));
        ListTasksResult result = response.getResult();
        assertNotNull(result);
        assertEquals(1, result.tasks().size());
        assertEquals(10, result.pageSize());
        assertEquals(1, result.totalSize());
        assertFalse(result.hasMoreResults());
    }

    @Test
    public void testParseCreateTaskPushNotificationConfigRequest_ValidProtoFormat() throws JsonProcessingException {
        String validRequest = """
            {
              "jsonrpc": "2.0",
              "method": "CreateTaskPushNotificationConfig",
              "id": "1",
              "params": {
                "taskId": "task-123",
                "tenant": "",
                "id": "config-456",
                "url": "https://example.com/callback",
                "authentication": {
                  "scheme": "jwt"
                }
              }
            }
            """;

        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(validRequest, null);

        assertNotNull(request);
        assertInstanceOf(CreateTaskPushNotificationConfigRequest.class, request);
        CreateTaskPushNotificationConfigRequest setRequest = (CreateTaskPushNotificationConfigRequest) request;
        assertEquals("2.0", setRequest.getJsonrpc());
        assertEquals("1", setRequest.getId());
        assertEquals("CreateTaskPushNotificationConfig", setRequest.getMethod());

        TaskPushNotificationConfig config = setRequest.getParams();
        assertNotNull(config);
        assertEquals("task-123", config.taskId());
        assertEquals("https://example.com/callback", config.url());
    }

    @Test
    public void testParseGetTaskPushNotificationConfigRequest_ValidProtoFormat() throws JsonProcessingException {
        String validRequest = """
            {
              "jsonrpc": "2.0",
              "method": "GetTaskPushNotificationConfig",
              "id": "2",
              "params": {
                "taskId": "task-123",
                "id": "config-456"
              }
            }
            """;

        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(validRequest, null);

        assertNotNull(request);
        assertInstanceOf(GetTaskPushNotificationConfigRequest.class, request);
        GetTaskPushNotificationConfigRequest getRequest = (GetTaskPushNotificationConfigRequest) request;
        assertEquals("2.0", getRequest.getJsonrpc());
        assertEquals("2", getRequest.getId());
        assertEquals("GetTaskPushNotificationConfig", getRequest.getMethod());
        assertNotNull(getRequest.getParams());
        assertEquals("task-123", getRequest.getParams().taskId());
    }

    @Test
    public void testParseMalformedJSON_ThrowsJsonSyntaxException() {
        String malformedRequest = """
            {
              "jsonrpc": "2.0",
              "method": "CreateTaskPushNotificationConfig",
              "params": {
                "parent": "tasks/task-123"
            """; // Missing closing braces

        JsonSyntaxException exception = assertThrows(JsonSyntaxException.class, () -> {
            JSONRPCUtils.parseRequestBody(malformedRequest, null);
        });
        assertEquals("java.io.EOFException: End of input at line 6 column 1 path $.params.parent", exception.getMessage());
    }

    @Test
    public void testParseInvalidParams_ThrowsInvalidParamsJsonMappingException() {
        String invalidParamsRequest = """
            {
              "jsonrpc": "2.0",
              "method": "CreateTaskPushNotificationConfig",
              "id": "3",
              "params": "not_a_dict"
            }
            """;

        InvalidParamsJsonMappingException exception = assertThrows(
            InvalidParamsJsonMappingException.class,
            () -> JSONRPCUtils.parseRequestBody(invalidParamsRequest, null)
        );
        assertEquals("3", exception.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".", "..", "a/b"})
    void invalidTaskIdIsReportedAsInvalidParamsWithRequestId(String taskId) {
        String request = """
                {"jsonrpc":"2.0","id":"request-1","method":"GetTask","params":{"id":"%s"}}
                """.formatted(taskId);
        InvalidParamsJsonMappingException error = assertThrows(InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseRequestBody(request, null));
        assertEquals("request-1", error.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        GET_TASK_METHOD, CANCEL_TASK_METHOD, LIST_TASK_METHOD, SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
        GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, SEND_MESSAGE_METHOD, LIST_TASK_PUSH_NOTIFICATION_CONFIG_METHOD,
        DELETE_TASK_PUSH_NOTIFICATION_CONFIG_METHOD, SEND_STREAMING_MESSAGE_METHOD, SUBSCRIBE_TO_TASK_METHOD
    })
    public void testParseOmittedParams_SameAsEmptyParams(String method) {
        // JSON-RPC 2.0 section 4: "params" MAY be omitted. An omitted "params" must be parsed
        // like an empty params object instead of escaping parseRequestBody as a NullPointerException.
        String omittedParamsRequest = """
            {"jsonrpc": "2.0", "method": "%s", "id": 7}
            """.formatted(method);
        String emptyParamsRequest = """
            {"jsonrpc": "2.0", "method": "%s", "id": 7, "params": {}}
            """.formatted(method);

        assertEquals(parseOutcome(emptyParamsRequest), parseOutcome(omittedParamsRequest));
    }

    private static Object parseOutcome(String body) {
        try {
            return JSONRPCUtils.parseRequestBody(body, null).getParams();
        } catch (JsonProcessingException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    @Test
    public void testParseOmittedParams_ListTasksWithoutParams() throws Exception {
        // All ListTasks fields are optional, so a request without "params" is valid.
        String omittedParamsRequest = """
            {
              "jsonrpc": "2.0",
              "method": "ListTasks",
              "id": 8
            }
            """;

        ListTasksRequest request = assertInstanceOf(ListTasksRequest.class,
            JSONRPCUtils.parseRequestBody(omittedParamsRequest, null));
        assertEquals(8, request.getId());
        assertNotNull(request.getParams());
    }

    @Test
    public void testParseExplicitNullParams_IsNotTreatedAsOmitted() {
        // Only an omitted "params" is normalized to {}. An explicit "params": null keeps its
        // existing handling, so ListTasks (valid without params) still rejects it.
        String explicitNullParamsRequest = """
            {"jsonrpc": "2.0", "method": "ListTasks", "id": 9, "params": null}
            """;

        assertThrows(
            JsonMappingException.class,
            () -> JSONRPCUtils.parseRequestBody(explicitNullParamsRequest, null)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"jsonrpc\": \"2.0\", \"method\": \"GetExtendedAgentCard\", \"id\": 10}",
        "{\"jsonrpc\": \"2.0\", \"method\": \"GetExtendedAgentCard\", \"id\": 10, \"params\": null}"
    })
    public void testParseGetExtendedAgentCard_AbsentParamsUnchanged(String body) throws Exception {
        // GetExtendedAgentCard keeps its own handling of absent params.
        GetExtendedAgentCardRequest request = assertInstanceOf(GetExtendedAgentCardRequest.class,
            JSONRPCUtils.parseRequestBody(body, null));
        assertEquals(10, request.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {SEND_MESSAGE_METHOD, SEND_STREAMING_MESSAGE_METHOD})
    public void testParseOmittedParams_RequiredFieldsMissing_ThrowsInvalidParams(String method) {
        // "message" is required, and the existing validation rejects "params": {} with Invalid params
        // (-32602). An omitted "params" must hit the same validation and keep the request id,
        // instead of failing with an internal error.
        String omittedParamsRequest = """
            {"jsonrpc": "2.0", "method": "%s", "id": 7}
            """.formatted(method);

        InvalidParamsJsonMappingException exception = assertThrows(
            InvalidParamsJsonMappingException.class,
            () -> JSONRPCUtils.parseRequestBody(omittedParamsRequest, null)
        );
        assertEquals(7, exception.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[]",
        "[{\"jsonrpc\": \"2.0\", \"method\": \"GetTask\", \"id\": 1, \"params\": {\"id\": \"task-1\"}}]",
        "\"GetTask\"",
        "42",
        "true",
        "null"
    })
    public void testParseNonObjectBody_ThrowsJsonMappingException(String body) {
        // JSON-RPC 2.0 section 5.1: a body that is valid JSON but not a Request object
        // (an array, including a batch, or a primitive) must yield InvalidRequest (-32600),
        // which the server routes derive from a plain JsonMappingException.
        JsonMappingException exception = assertThrows(
            JsonMappingException.class,
            () -> JSONRPCUtils.parseRequestBody(body, null)
        );
        assertEquals(JsonMappingException.class, exception.getClass());
    }

    @Test
    public void testParseInvalidProtoStructure_ThrowsInvalidParamsJsonMappingException() {
        String invalidStructure = """
            {
              "jsonrpc": "2.0",
              "method": "CreateTaskPushNotificationConfig",
              "id": "4",
              "params": {
                "authentication": "not-an-object"
              }
            }
            """;

        InvalidParamsJsonMappingException exception = assertThrows(
            InvalidParamsJsonMappingException.class,
            () -> JSONRPCUtils.parseRequestBody(invalidStructure, null)
        );
        assertEquals("4", exception.getId());
        assertEquals(ERROR_MESSAGE.formatted("message object"), exception.getMessage());
    }

    @Test
    public void testParseNumericalTimestampThrowsInvalidParamsJsonMappingException() {
        String validRequest = """
            {
              "jsonrpc": "2.0",
              "method": "ListTasks",
              "id": "1",
              "params": {
                "statusTimestampAfter": "2023-10-27T10:00:00Z"
              }
            }
            """;
        String invalidRequest = """
            {
              "jsonrpc": "2.0",
              "method": "ListTasks",
              "id": "2",
              "params": {
                "statusTimestampAfter": "1"
              }
            }
            """;

        try {
            A2ARequest<?> request = JSONRPCUtils.parseRequestBody(validRequest, null);
            assertEquals("1", request.getId());
        } catch (JsonProcessingException e) {
            fail(e);
        }
        InvalidParamsJsonMappingException exception = assertThrows(
                InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseRequestBody(invalidRequest, null)
        );
        assertEquals("2", exception.getId());
    }

    @Test
    public void testInvalidRoleDoesNotExposeProtoEnumType() {
        String request = """
            {"jsonrpc":"2.0","id":"1","method":"SendMessage","params":{
              "message":{"role":"system_user","parts":[{"text":"hi"}],"metadata":{}}}}
            """;
        InvalidParamsJsonMappingException exception = assertThrows(InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseRequestBody(request, null));
        assertEquals("1", exception.getId());
        assertEquals(ERROR_MESSAGE.formatted("Invalid value for field role"), exception.getMessage());
    }

    @Test
    public void testInvalidTaskStatusIdentifiesField() {
        String request = """
            {"jsonrpc":"2.0","id":"2","method":"ListTasks","params":{"status":"wrong"}}
            """;
        InvalidParamsJsonMappingException exception = assertThrows(InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseRequestBody(request, null));
        assertEquals("2", exception.getId());
        assertEquals(ERROR_MESSAGE.formatted("Invalid value for field status"), exception.getMessage());
    }

    @Test
    public void testInvalidEnumWithTrailingJsonFallsBackToGenericError() {
        InvalidParamsJsonMappingException exception = assertThrows(InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseJsonString("{\"status\":\"wrong\"} trailing",
                        org.a2aproject.sdk.grpc.ListTasksRequest.newBuilder(), "2"));
        assertEquals("2", exception.getId());
        assertEquals(ERROR_MESSAGE.formatted("Invalid enum value: wrong"), exception.getMessage());
    }

    @Test
    public void testInvalidNumericAndBooleanValues() {
        for (String params : List.of("\"pageSize\":\"bad\"", "\"includeArtifacts\":\"bad\"",
                "\"includeArtifacts\":123")) {
            String request = """
                {"jsonrpc":"2.0","id":"type-error","method":"ListTasks","params":{%s}}
                """.formatted(params);
            JsonProcessingException exception = assertThrows(JsonProcessingException.class,
                    () -> JSONRPCUtils.parseRequestBody(request, null), params);
            assertTrue(exception.getMessage().contains("Invalid request content"), exception.getMessage());
            assertFalse(exception.getMessage().contains("lf.a2a.v1."), exception.getMessage());
            assertFalse(exception.getMessage().contains("google.protobuf."), exception.getMessage());
        }
    }

    @Test
    public void testNumericStringIsAcceptedForIntegerField() throws JsonProcessingException {
        String request = """
            {"jsonrpc":"2.0","id":"numeric-string","method":"ListTasks","params":{"pageSize":"12"}}
            """;
        ListTasksRequest parsed = assertInstanceOf(ListTasksRequest.class, JSONRPCUtils.parseRequestBody(request, null));
        assertEquals(12, parsed.getParams().pageSize());
    }

    @Test
    public void testBooleanValuesAreAccepted() throws JsonProcessingException {
        for (boolean value : new boolean[] {true, false}) {
            String request = """
                {"jsonrpc":"2.0","id":"boolean","method":"ListTasks","params":{"includeArtifacts":%s}}
                """.formatted(value);
            ListTasksRequest parsed = assertInstanceOf(ListTasksRequest.class, JSONRPCUtils.parseRequestBody(request, null));
            assertEquals(value, parsed.getParams().shouldIncludeArtifacts());
            if (!value) {
                assertNull(parsed.getParams().includeArtifacts());
            }
        }
    }

    @Test
    public void testNumericValueForStringField() throws JsonProcessingException {
        String request = """
            {"jsonrpc":"2.0","id":"number","method":"ListTasks","params":{"contextId":123}}
            """;
        ListTasksRequest parsed = assertInstanceOf(ListTasksRequest.class, JSONRPCUtils.parseRequestBody(request, null));
        assertEquals("123", parsed.getParams().contextId());
    }

    @Test
    public void testTimestampValues() throws JsonProcessingException {
        String valid = """
            {"jsonrpc":"2.0","id":"timestamp","method":"ListTasks",
             "params":{"statusTimestampAfter":"2023-10-27T10:00:00Z"}}
            """;
        ListTasksRequest parsed = assertInstanceOf(ListTasksRequest.class, JSONRPCUtils.parseRequestBody(valid, null));
        assertEquals(java.time.Instant.parse("2023-10-27T10:00:00Z"), parsed.getParams().statusTimestampAfter());

        for (String value : List.of("\"not-a-timestamp\"", "123")) {
            String invalid = """
                {"jsonrpc":"2.0","id":"timestamp","method":"ListTasks",
                 "params":{"statusTimestampAfter":%s}}
                """.formatted(value);
            JsonProcessingException exception = assertThrows(JsonProcessingException.class,
                    () -> JSONRPCUtils.parseRequestBody(invalid, null), value);
            assertFalse(exception.getMessage().contains("lf.a2a.v1."), exception.getMessage());
            assertFalse(exception.getMessage().contains("google.protobuf."), exception.getMessage());
        }
    }

    @Test
    public void testParseMissingField_ThrowsInvalidParamsError() throws JsonMappingException {
        String missingRoleMessage=  """
           {
              "jsonrpc":"2.0",
              "method":"SendMessage",
              "id": "18",
              "params":{
                "message":{
                  "messageId":"message-1234",
                  "contextId":"context-1234",
                  "parts":[
                    {
                      "text":"tell me a joke"
                    }
                  ],
                  "metadata":{
                    
                  }
                }
              }
            }""";
        InvalidParamsJsonMappingException exception = assertThrows(
                InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseRequestBody(missingRoleMessage, null)
        );
        assertEquals("18", exception.getId());
    }

    @Test
    public void testParseUnknownFields_AreIgnored() throws JsonProcessingException {
        String unknownFieldMessage = """
           {
              "jsonrpc":"2.0",
              "method":"SendMessage",
              "id": "18",
              "params":{
                "message":{
                  "role": "ROLE_AGENT",
                  "unknown":"field",
                  "messageId":"message-1234",
                  "contextId":"context-1234",
                  "parts":[
                    {
                      "text":"tell me a joke"
                    }
                  ],
                  "metadata":{

                  }
                },
                "unknownParam": 42
              }
            }""";
        SendMessageRequest request = assertInstanceOf(SendMessageRequest.class,
                JSONRPCUtils.parseRequestBody(unknownFieldMessage, null));
        assertEquals("18", request.getId());
        assertEquals("message-1234", request.getParams().message().messageId());
        assertEquals(Message.Role.ROLE_AGENT, request.getParams().message().role());
    }

    @Test
    public void testParseResponseUnknownFields_AreIgnored() throws JsonProcessingException {
        String json = """
                {
                  "jsonrpc": "2.0",
                  "id": "1",
                  "result": {
                    "id": "task-1",
                    "contextId": "context-1",
                    "status": {
                      "state": "TASK_STATE_COMPLETED",
                      "unknownStatusField": true
                    },
                    "unknownTaskField": {"nested": "value"}
                  }
                }
                """;
        GetTaskResponse response = assertInstanceOf(GetTaskResponse.class,
                JSONRPCUtils.parseResponseBody(json, GET_TASK_METHOD));
        Task task = response.getResult();
        assertNotNull(task);
        assertEquals("task-1", task.id());
        assertEquals("context-1", task.contextId());
    }

    @Test
    public void testSendMessageAcceptsExtraRequestParameter() throws Exception {
        String json = """
                {"jsonrpc":"2.0","id":1,"method":"SendMessage","params":{
                  "message":{"messageId":"dm-extra-001-msg","role":"ROLE_USER",
                    "parts":[{"text":"tck-complete-task extra field"}]},
                  "x_custom_field":"test"
                }}
                """;

        SendMessageRequest request = assertInstanceOf(SendMessageRequest.class, JSONRPCUtils.parseRequestBody(json, null));
        assertEquals("dm-extra-001-msg", request.getParams().message().messageId());
    }

    @Test
    public void testStreamingMessageAcceptsExtraRequestParameter() throws Exception {
        String json = """
                {"jsonrpc":"2.0","id":1,"method":"SendStreamingMessage","params":{
                  "message":{"messageId":"message-1","role":"ROLE_USER","parts":[{"text":"hello"}]},
                  "extra":{"arbitrary":true}
                }}
                """;
        assertInstanceOf(SendStreamingMessageRequest.class, JSONRPCUtils.parseRequestBody(json, null));
    }

    @Test
    public void testSendMessageStillRequiresMessageAndIgnoresNestedExtras() throws Exception {
        for (String method : List.of("SendMessage", "SendStreamingMessage")) {
            String missing = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method
                    + "\",\"params\":{\"extra\":true}}";
            assertThrows(JsonProcessingException.class, () -> JSONRPCUtils.parseRequestBody(missing, null));
            String nested = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method
                    + "\",\"params\":{\"message\":{\"role\":\"ROLE_USER\",\"messageId\":\"m\","
                    + "\"parts\":[{\"text\":\"hello\"}],\"extra\":true}}}";
            A2ARequest<?> request = JSONRPCUtils.parseRequestBody(nested, null);
            MessageSendParams params = request instanceof SendMessageRequest send
                    ? send.getParams()
                    : assertInstanceOf(SendStreamingMessageRequest.class, request).getParams();
            assertEquals("m", params.message().messageId());
        }
    }

    @Test
    void ignoresExtraParametersForOtherMethods() throws Exception {
        String json = """
                {"jsonrpc":"2.0","id":1,"method":"GetTask",
                 "params":{"id":"task-1","histroyLength":2}}
                """;
        GetTaskRequest request = assertInstanceOf(GetTaskRequest.class, JSONRPCUtils.parseRequestBody(json, null));
        assertEquals("task-1", request.getParams().id());
        assertNull(request.getParams().historyLength());
    }

    @Test
    void streamingMessageWithoutTaskIdOmitsItFromJsonRpcResult() {
        Message message = Message.builder().role(Message.Role.ROLE_AGENT)
                .parts(Collections.singletonList(new TextPart("hello")))
                .messageId("stream-message").contextId("context").build();
        String json = JSONRPCUtils.toJsonRPCResultResponse("id", ProtoUtils.ToProto.taskOrMessageStream(message));
        JsonObject resultMessage = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("result").getAsJsonObject("message");
        assertFalse(resultMessage.has("taskId"));
        assertEquals("context", resultMessage.get("contextId").getAsString());
    }

    @Test
    public void testParseListTasks_UnknownFieldIgnoredAndStatusKept() throws JsonProcessingException {
        String request = """
            {
              "jsonrpc": "2.0",
              "method": "ListTasks",
              "id": "20",
              "params": {
                "status": "TASK_STATE_WORKING",
                "unknownParam": 42
              }
            }
            """;
        ListTasksRequest parsed = assertInstanceOf(ListTasksRequest.class,
            JSONRPCUtils.parseRequestBody(request, null));
        assertEquals(TaskState.TASK_STATE_WORKING, parsed.getParams().status());
    }

    @Test
    public void testParseListTasks_UnrecognizedStatusValue_ThrowsInvalidParams() {
        // Unknown field names are ignored, but an unrecognized value for a known enum field is
        // still rejected. Dropping it would turn the status filter into no filter at all.
        String request = """
            {
              "jsonrpc": "2.0",
              "method": "ListTasks",
              "id": "21",
              "params": {
                "status": "NOT_A_TASK_STATE"
              }
            }
            """;
        InvalidParamsJsonMappingException exception = assertThrows(
            InvalidParamsJsonMappingException.class,
            () -> JSONRPCUtils.parseRequestBody(request, null)
        );
        assertEquals("21", exception.getId());
    }

    @Test
    public void testParseResponse_UnrecognizedEnumValue_Throws() {
        String json = """
                {
                  "jsonrpc": "2.0",
                  "id": "1",
                  "result": {
                    "id": "task-1",
                    "contextId": "context-1",
                    "status": {
                      "state": "NOT_A_TASK_STATE"
                    },
                    "unknownTaskField": true
                  }
                }
                """;
        assertThrows(
            JsonProcessingException.class,
            () -> JSONRPCUtils.parseResponseBody(json, GET_TASK_METHOD)
        );
    }

    @Test
    public void testParseResponseEvent_UnrecognizedEnumValue_Throws() {
        String json = """
                {
                  "jsonrpc": "2.0",
                  "id": "1",
                  "result": {
                    "statusUpdate": {
                      "taskId": "task-1",
                      "contextId": "context-1",
                      "status": {
                        "state": "NOT_A_TASK_STATE"
                      },
                      "unknownEventField": true
                    }
                  }
                }
                """;
        assertThrows(
            JsonProcessingException.class,
            () -> JSONRPCUtils.parseResponseEvent(json)
        );
    }

    @Test
    public void testParseInvalidTypeWithNullId_UsesEmptyStringSentinel() throws Exception {
        // Test the low-level convertProtoBufExceptionToJsonProcessingException with null ID
        // This tests the sentinel value logic directly
        com.google.protobuf.InvalidProtocolBufferException protoException =
            new com.google.protobuf.InvalidProtocolBufferException("Expected ENUM but found \"INVALID_VALUE\"");

        // Use reflection to call the private method for testing
        java.lang.reflect.Method method = JSONRPCUtils.class.getDeclaredMethod(
            "convertProtoBufExceptionToJsonProcessingException",
            com.google.protobuf.InvalidProtocolBufferException.class,
            Object.class
        );
        method.setAccessible(true);

        JsonProcessingException exception = (JsonProcessingException) method.invoke(
            null,
            protoException,
            null  // null ID
        );

        // Should be InvalidParamsJsonMappingException with empty string sentinel
        assertInstanceOf(InvalidParamsJsonMappingException.class, exception,
            "Expected InvalidParamsJsonMappingException for proto error");
        InvalidParamsJsonMappingException invalidParamsException = (InvalidParamsJsonMappingException) exception;
        assertEquals("", invalidParamsException.getId(),
            "Expected empty string sentinel when ID is null");
    }

    @Test
    public void testParseInvalidTypeWithValidId_PreservesId() throws Exception {
        // Test the low-level convertProtoBufExceptionToJsonProcessingException with valid ID
        com.google.protobuf.InvalidProtocolBufferException protoException =
            new com.google.protobuf.InvalidProtocolBufferException("Expected ENUM but found \"INVALID_VALUE\"");

        // Use reflection to call the private method for testing
        java.lang.reflect.Method method = JSONRPCUtils.class.getDeclaredMethod(
            "convertProtoBufExceptionToJsonProcessingException",
            com.google.protobuf.InvalidProtocolBufferException.class,
            Object.class
        );
        method.setAccessible(true);

        JsonProcessingException exception = (JsonProcessingException) method.invoke(
            null,
            protoException,
            42  // Valid ID
        );

        // Should be InvalidParamsJsonMappingException with preserved ID
        assertInstanceOf(InvalidParamsJsonMappingException.class, exception,
            "Expected InvalidParamsJsonMappingException for proto error");
        InvalidParamsJsonMappingException invalidParamsException = (InvalidParamsJsonMappingException) exception;
        assertEquals(42, invalidParamsException.getId(),
            "Expected actual ID to be preserved when present");
    }

    @Test
    public void testGenerateCreateTaskPushNotificationConfigResponse_Success() throws Exception {
        String responseJson = """
            {
              "jsonrpc": "2.0",
              "id": 1,
              "result": {
                "tenant": "tenant",
                "taskId": "task-123",
                "id": "config-456",
                "url": "https://example.com/callback"
              }
            }
            """;

        CreateTaskPushNotificationConfigResponse response =
            (CreateTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(responseJson, SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertEquals(1, response.getId());
        assertNotNull(response.getResult());
        assertEquals("task-123", response.getResult().taskId());
        assertEquals("https://example.com/callback", response.getResult().url());
    }

    @Test
    public void testGenerateGetTaskPushNotificationConfigResponse_Success() throws Exception {
        String responseJson = """
            {
              "jsonrpc": "2.0",
              "id": 2,
              "result": {
                "tenant": "tenant",
                "taskId": "task-123",
                "id": "config-456",
                "url": "https://example.com/callback"
              }
            }
            """;

        GetTaskPushNotificationConfigResponse response =
            (GetTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(responseJson, GET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertEquals(2, response.getId());
        assertNotNull(response.getResult());
        assertEquals("task-123", response.getResult().taskId());
        assertEquals("https://example.com/callback", response.getResult().url());
    }

    @Test
    public void testParseErrorResponse_InvalidParams() throws Exception {
        String errorResponse = """
            {
              "jsonrpc": "2.0",
              "id": "5",
              "error": {
                "code": -32602,
                "message": "Invalid params"
              }
            }
            """;

        CreateTaskPushNotificationConfigResponse response =
            (CreateTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(errorResponse, SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertEquals("5", response.getId());
        assertNotNull(response.getError());
        assertInstanceOf(InvalidParamsError.class, response.getError());
        assertEquals(-32602, response.getError().getCode());
        assertEquals("Invalid params", response.getError().getMessage());
    }

    @Test
    public void testParseErrorResponse_ParseError() throws Exception {
        String errorResponse = """
            {
              "jsonrpc": "2.0",
              "id": 6,
              "error": {
                "code": -32700,
                "message": "Parse error"
              }
            }
            """;

        CreateTaskPushNotificationConfigResponse response =
            (CreateTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(errorResponse, SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertEquals(6, response.getId());
        assertNotNull(response.getError());
        assertInstanceOf(JSONParseError.class, response.getError());
        assertEquals(-32700, response.getError().getCode());
        assertEquals("Parse error", response.getError().getMessage());
    }

    @Test
    public void testToJsonRPCErrorResponse_KnownErrorCode_ProducesDataArray() {
        TaskNotFoundError error = new TaskNotFoundError();

        String json = JSONRPCUtils.toJsonRPCErrorResponse("req-1", error);

        var jsonObject = JsonParser.parseString(json).getAsJsonObject();
        var errorObj = jsonObject.getAsJsonObject("error");
        assertTrue(errorObj.has("data"), "error should have a 'data' field");
        assertTrue(errorObj.get("data").isJsonArray(), "'data' field should be a JSON array");
        JsonArray dataArray = errorObj.getAsJsonArray("data");
        assertEquals(1, dataArray.size());
        var detail = dataArray.get(0).getAsJsonObject();
        assertEquals(ErrorDetail.ERROR_INFO_TYPE, detail.get("@type").getAsString());
        assertEquals("TASK_NOT_FOUND", detail.get("reason").getAsString());
        assertEquals(ErrorDetail.ERROR_DOMAIN, detail.get("domain").getAsString());
    }

    @Test
    public void testProcessError_ArrayFormData_ExtractsFirstElement() throws Exception {
        String errorResponse = """
            {
              "jsonrpc": "2.0",
              "id": "8",
              "error": {
                "code": -32001,
                "message": "Task not found",
                "data": [
                  {
                    "@type": "type.googleapis.com/google.rpc.ErrorInfo",
                    "reason": "TASK_NOT_FOUND",
                    "domain": "a2a-protocol.org",
                    "metadata": {}
                  }
                ]
              }
            }
            """;

        CreateTaskPushNotificationConfigResponse response =
            (CreateTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(errorResponse, SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertInstanceOf(TaskNotFoundError.class, response.getError());
        assertEquals(-32001, response.getError().getCode());
        assertEquals("Task not found", response.getError().getMessage());
    }

    @Test
    public void testProcessError_ArrayFormData_NonObjectElement_DoesNotThrow() throws Exception {
        // Verifies that a non-object first array element does not cause a ClassCastException
        String errorResponse = """
            {
              "jsonrpc": "2.0",
              "id": "9",
              "error": {
                "code": -32001,
                "message": "Task not found",
                "data": ["unexpected-string-element"]
              }
            }
            """;

        CreateTaskPushNotificationConfigResponse response =
            (CreateTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(errorResponse, SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertInstanceOf(TaskNotFoundError.class, response.getError());
        // details should be empty since the array element was not an object
        assertTrue(response.getError().getDetails().isEmpty());
    }

    @Test
    public void testToJsonRPCErrorResponse_RoundTrip() throws Exception {
        TaskNotFoundError original = new TaskNotFoundError("Custom message", null);

        String json = JSONRPCUtils.toJsonRPCErrorResponse("req-rt", original);
        CreateTaskPushNotificationConfigResponse response =
            (CreateTaskPushNotificationConfigResponse) JSONRPCUtils.parseResponseBody(
                json,
                SET_TASK_PUSH_NOTIFICATION_CONFIG_METHOD);

        assertNotNull(response);
        assertInstanceOf(TaskNotFoundError.class, response.getError());
        assertEquals(-32001, response.getError().getCode());
        assertEquals("Custom message", response.getError().getMessage());
    }

    @Test
    public void testToJsonRPCRequest_doesNotHtmlEscapeAngleBrackets() {
        // Reproduce issue #892: HTML special characters in message text were escaped
        // to Unicode sequences (< for <, > for >) by JsonFormat.printer().
        MessageSendParams params = new MessageSendParams(
            Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("<event-topic>")))
                .contextId("context-1234")
                .messageId("message-1234")
                .build(),
            null, null
        );
        org.a2aproject.sdk.grpc.SendMessageRequest protoRequest =
            ProtoUtils.ToProto.sendMessageRequest(params);

        String json = JSONRPCUtils.toJsonRPCRequest("test-id", SEND_MESSAGE_METHOD, protoRequest);

        assertTrue(json.contains("<event-topic>"),
            "JSON should preserve literal '<event-topic>' but got: " + json);
        assertFalse(json.contains("\\u003c"),
            "JSON must not contain HTML-escaped '<' (\\u003c) but got: " + json);
        assertFalse(json.contains("\\u003e"),
            "JSON must not contain HTML-escaped '>' (\\u003e) but got: " + json);
    }

    @Test
    public void testToJsonRPCResultResponse_doesNotHtmlEscapeAngleBrackets() {
        // Reproduce issue #892: server responses must also send literal angle brackets.
        Message message = Message.builder()
            .role(Message.Role.ROLE_AGENT)
            .parts(Collections.singletonList(new TextPart("<result>")))
            .contextId("context-1234")
            .messageId("message-5678")
            .build();
        SendMessageResponse protoResponse = ProtoUtils.ToProto.taskOrMessage(message);

        String json = JSONRPCUtils.toJsonRPCResultResponse("test-id", protoResponse);

        assertTrue(json.contains("<result>"),
            "JSON should preserve literal '<result>' but got: " + json);
        assertFalse(json.contains("\\u003c"),
            "JSON must not contain HTML-escaped '<' (\\u003c) but got: " + json);
        assertFalse(json.contains("\\u003e"),
            "JSON must not contain HTML-escaped '>' (\\u003e) but got: " + json);
    }

    @Test
    public void testToJsonRPCResultResponse_preservesEscapesInStreamingToolResults() throws Exception {
        String text = "Literal escapes: \\u003e \\u0027; backslashes: \\> \\'; actual: > '";
        org.a2aproject.sdk.grpc.Artifact artifact = org.a2aproject.sdk.grpc.Artifact.newBuilder()
                .setArtifactId("tool-result")
                .addParts(org.a2aproject.sdk.grpc.Part.newBuilder()
                        .setData(Value.newBuilder().setStructValue(Struct.newBuilder()
                                .putFields("result", Value.newBuilder()
                                        .setStringValue(text).build()))))
                .build();
        StreamResponse original = StreamResponse.newBuilder()
                .setArtifactUpdate(org.a2aproject.sdk.grpc.TaskArtifactUpdateEvent.newBuilder()
                        .setTaskId("task-1")
                        .setArtifact(artifact))
                .build();

        String json = JSONRPCUtils.toJsonRPCResultResponse("stream-id", original);
        JsonObject envelope = JsonParser.parseString(json).getAsJsonObject();
        StreamResponse.Builder parsed = StreamResponse.newBuilder();
        JsonFormat.parser().merge(envelope.get("result").toString(), parsed);
        assertEquals(original, parsed.build());
    }

    @Test
    public void testToJsonRPCRequest_omitsFieldsWithoutPresence() throws Exception {
        // Issue #770: the client used to force every proto3 field with implicit presence into
        // the payload as "" / [] / false, so a peer could no longer tell "not supplied" (mint a
        // task id) from "supplied but empty" (reject, or echo an empty id back).
        MessageSendParams params = new MessageSendParams(
            Message.builder()
                .role(Message.Role.ROLE_USER)
                .parts(Collections.singletonList(new TextPart("hello")))
                .messageId("message-1")
                .build(),
            null, null
        );
        org.a2aproject.sdk.grpc.SendMessageRequest protoRequest =
            ProtoUtils.ToProto.sendMessageRequest(params);

        String json = JSONRPCUtils.toJsonRPCRequest("test-id", SEND_MESSAGE_METHOD, protoRequest);
        JsonObject paramsNode = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("params");
        JsonObject message = paramsNode.getAsJsonObject("message");
        JsonObject textPart = message.getAsJsonArray("parts").get(0).getAsJsonObject();

        assertFalse(paramsNode.has("tenant"),
            "unset 'tenant' must be omitted from the request, got: " + json);
        assertFalse(message.has("taskId"),
            "unset 'taskId' must be omitted from the request, got: " + json);
        assertFalse(message.has("contextId"),
            "unset 'contextId' must be omitted from the request, got: " + json);
        assertFalse(message.has("extensions"),
            "unset 'extensions' must be omitted from the request, got: " + json);
        assertFalse(message.has("referenceTaskIds"),
            "unset 'referenceTaskIds' must be omitted from the request, got: " + json);
        assertFalse(textPart.has("filename"),
            "unset 'filename' must be omitted from the request, got: " + json);
        assertFalse(textPart.has("mediaType"),
            "unset 'mediaType' must be omitted from the request, got: " + json);

        SendMessageRequest roundTripped = assertInstanceOf(SendMessageRequest.class,
            JSONRPCUtils.parseRequestBody(json, null));
        assertEquals("message-1", roundTripped.getParams().message().messageId());
        assertEquals("hello", ((TextPart) roundTripped.getParams().message().parts().get(0)).text());
    }

    @Test
    public void testToJsonRPCResultResponse_stillPrintsFieldsWithoutPresence() {
        // The split is deliberate: only the client request printer omits fields without
        // presence. Responses keep printing them so a client sees the full payload shape.
        Message message = Message.builder()
            .role(Message.Role.ROLE_AGENT)
            .parts(Collections.singletonList(new TextPart("hi")))
            .messageId("message-1")
            .build();
        SendMessageResponse protoResponse = ProtoUtils.ToProto.taskOrMessage(message);

        String json = JSONRPCUtils.toJsonRPCResultResponse("test-id", protoResponse);
        JsonObject resultMessage = JsonParser.parseString(json).getAsJsonObject()
            .getAsJsonObject("result").getAsJsonObject("message");

        assertTrue(resultMessage.has("contextId"),
            "the response printer must keep printing fields without presence, got: " + json);
        assertEquals("", resultMessage.get("contextId").getAsString());
    }

    @Test
    void parseGetExtendedAgentCardWithTenantParams() throws Exception {
        String json = """
                {"jsonrpc": "2.0", "id": "1", "method": "GetExtendedAgentCard", "params": {"tenant": "acme"}}
                """;
        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(json, null);
        assertInstanceOf(GetExtendedAgentCardRequest.class, request);
        GetExtendedAgentCardRequest extRequest = (GetExtendedAgentCardRequest) request;
        assertNotNull(extRequest.getParams());
        assertEquals("acme", extRequest.getParams().tenant());
    }

    @Test
    void parseGetExtendedAgentCardWithNoParams() throws Exception {
        String json = """
                {"jsonrpc": "2.0", "id": "2", "method": "GetExtendedAgentCard"}
                """;
        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(json, null);
        assertInstanceOf(GetExtendedAgentCardRequest.class, request);
    }

    @Test
    void parseGetExtendedAgentCardWithNullParams() throws Exception {
        String json = """
                {"jsonrpc": "2.0", "id": "3", "method": "GetExtendedAgentCard", "params": null}
                """;
        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(json, null);
        assertInstanceOf(GetExtendedAgentCardRequest.class, request);
    }

    @Test
    void parseGetExtendedAgentCardWithUrlTenant() throws Exception {
        String json = """
                {"jsonrpc": "2.0", "id": "4", "method": "GetExtendedAgentCard"}
                """;
        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(json, "url-tenant");
        assertInstanceOf(GetExtendedAgentCardRequest.class, request);
        GetExtendedAgentCardRequest extRequest = (GetExtendedAgentCardRequest) request;
        assertNotNull(extRequest.getParams());
        assertEquals("url-tenant", extRequest.getParams().tenant());
    }

    @Test
    void parseGetExtendedAgentCardBodyTenantTakesPrecedence() throws Exception {
        String json = """
                {"jsonrpc": "2.0", "id": "5", "method": "GetExtendedAgentCard", "params": {"tenant": "body-tenant"}}
                """;
        A2ARequest<?> request = JSONRPCUtils.parseRequestBody(json, "url-tenant");
        assertInstanceOf(GetExtendedAgentCardRequest.class, request);
        GetExtendedAgentCardRequest extRequest = (GetExtendedAgentCardRequest) request;
        assertNotNull(extRequest.getParams());
        assertEquals("body-tenant", extRequest.getParams().tenant());
    }

    @Test
    public void testRequestAndResponseEmptyMessageIdsKeepDistinctErrors() {
        String body = """
                {"jsonrpc":"2.0","id":"empty-message","method":"SendMessage","params":{
                  "message":{"messageId":"","role":"ROLE_USER","parts":[{"text":"hello"}]}}}
                """;
        InvalidParamsJsonMappingException requestError = assertThrows(InvalidParamsJsonMappingException.class,
                () -> JSONRPCUtils.parseRequestBody(body, null));
        assertEquals("Required field cannot be null or empty", requestError.getMessage());
        assertEquals("empty-message", requestError.getId());
        InvalidParamsError responseError = assertThrows(InvalidParamsError.class,
                () -> ProtoUtils.FromProto.message(org.a2aproject.sdk.grpc.Message.getDefaultInstance()));
        assertEquals("Invalid parameters", responseError.getMessage());
    }

    // Regression tests for issue #1253: getAndValidateId threw and caught NumberFormatException
    // on every SSE event when the request ID was a UUID string (the client default).

    @Test
    public void testGetAndValidateId_UuidStringId_ReturnsString() throws Exception {
        // UUID string IDs are the client default. The fix checks the primitive type first
        // so no exception is thrown, and the value is returned as-is.
        String uuid = "550e8400-e29b-41d4-a716-446655440000";
        JsonObject json = JsonParser.parseString("{\"id\": \"" + uuid + "\"}").getAsJsonObject();
        Object id = JSONRPCUtils.getAndValidateId(json);
        assertInstanceOf(String.class, id, "UUID string ID must be returned as String");
        assertEquals(uuid, id);
    }

    @Test
    public void testGetAndValidateId_NumericStringId_ReturnsString() throws Exception {
        // String primitives are never parsed as integers, even if they look numeric.
        // This avoids NumberFormatException overflow for values outside Integer range.
        JsonObject json = JsonParser.parseString("{\"id\": \"123\"}").getAsJsonObject();
        Object id = JSONRPCUtils.getAndValidateId(json);
        assertInstanceOf(String.class, id, "Numeric string ID must be returned as String");
        assertEquals("123", id);
    }

    @Test
    public void testGetAndValidateId_NumericStringIdOutsideIntRange_ReturnsString() throws Exception {
        // Large numeric strings previously caused an uncaught NumberFormatException
        // due to integer overflow after the pattern match. Now returned safely as String.
        JsonObject json = JsonParser.parseString("{\"id\": \"2147483648\"}").getAsJsonObject();
        Object id = JSONRPCUtils.getAndValidateId(json);
        assertInstanceOf(String.class, id, "Out-of-range numeric string ID must be returned as String");
        assertEquals("2147483648", id);
    }

    @Test
    public void testGetAndValidateId_NumericId_ReturnsInteger() throws Exception {
        // JSON number literals (not strings) are returned as Integer.
        JsonObject json = JsonParser.parseString("{\"id\": 42}").getAsJsonObject();
        Object id = JSONRPCUtils.getAndValidateId(json);
        assertInstanceOf(Integer.class, id, "JSON number ID must be returned as Integer");
        assertEquals(42, id);
    }

    @ParameterizedTest
    @ValueSource(longs = {Integer.MIN_VALUE - 1L, Integer.MAX_VALUE + 1L, 1766392664123L, Long.MAX_VALUE})
    public void testGetAndValidateId_NumericIdOutsideIntRange_KeepsValue(long requestId) throws Exception {
        JsonObject request = JsonParser.parseString("{\"id\": " + requestId + "}").getAsJsonObject();
        Object id = JSONRPCUtils.getAndValidateId(request);
        assertEquals(requestId, id);

        String response = JSONRPCUtils.toJsonRPCErrorResponse(id, new TaskNotFoundError());
        assertEquals(requestId, JsonParser.parseString(response).getAsJsonObject().get("id").getAsLong());
    }

}
