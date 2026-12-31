package com.forkbench.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * A small MCP (Model Context Protocol) server over Streamable HTTP.
 * It listens on localhost only and runs tools inside the open Forkbench page.
 */
public class McpServer {

    public interface JsRunner {
        /** Runs a script in the WebView and returns the string result, or null on failure. */
        String run(String js);
    }

    private static final int FIRST_PORT = 3010;
    private static final int LAST_PORT = 3020;
    private static final String PROTOCOL_VERSION = "2025-03-26";
    private static final int MAX_BODY = 4 * 1024 * 1024;

    private static final String TOOLS_JSON = """
            [
              {
                "name": "get_project_info",
                "description": "Get the open project: name, format, mode, element counts and the current selection.",
                "inputSchema": {"type": "object", "properties": {}}
              },
              {
                "name": "list_elements",
                "description": "List cubes and/or groups in the open project with position, size and selection state.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "type": {"type": "string", "enum": ["cube", "group", "all"], "description": "Which elements to list. Default: cube."}
                  }
                }
              },
              {
                "name": "create_cube",
                "description": "Create a new cube in the open project, select it and add it to the undo history.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "name": {"type": "string", "description": "Cube name."},
                    "size": {"type": "array", "items": {"type": "number"}, "minItems": 3, "maxItems": 3, "description": "Size [x, y, z] in pixels. Default 1,1,1."},
                    "position": {"type": "array", "items": {"type": "number"}, "minItems": 3, "maxItems": 3, "description": "Start corner [x, y, z]. Default 0,0,0."},
                    "color": {"type": "integer", "description": "Marker color index."}
                  }
                }
              },
              {
                "name": "update_cube",
                "description": "Change an existing cube: name, size, position, rotation, origin, color or visibility. Find it by uuid or current name.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "uuid": {"type": "string"},
                    "name": {"type": "string"},
                    "newName": {"type": "string"},
                    "size": {"type": "array", "items": {"type": "number"}, "minItems": 3, "maxItems": 3},
                    "position": {"type": "array", "items": {"type": "number"}, "minItems": 3, "maxItems": 3},
                    "rotation": {"type": "array", "items": {"type": "number"}, "minItems": 3, "maxItems": 3},
                    "origin": {"type": "array", "items": {"type": "number"}, "minItems": 3, "maxItems": 3},
                    "color": {"type": "integer"},
                    "visible": {"type": "boolean"}
                  }
                }
              },
              {
                "name": "select_elements",
                "description": "Select cubes by name or uuid.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "names": {"type": "array", "items": {"type": "string"}, "description": "Cube names or uuids."}
                  },
                  "required": ["names"]
                }
              },
              {
                "name": "delete_elements",
                "description": "Delete cubes by name or uuid. If names is empty, delete the selected cubes.",
                "inputSchema": {
                  "type": "object",
                  "properties": {
                    "names": {"type": "array", "items": {"type": "string"}}
                  }
                }
              },
              {
                "name": "list_textures",
                "description": "List textures in the open project.",
                "inputSchema": {"type": "object", "properties": {}}
              }
            ]
            """;

    private final JsRunner jsRunner;
    private final boolean allowLan;
    private ServerSocket serverSocket;
    private Thread thread;
    private volatile boolean running;
    private volatile int port = -1;
    private volatile String error;

    public McpServer(JsRunner jsRunner, boolean allowLan) {
        this.jsRunner = jsRunner;
        this.allowLan = allowLan;
    }

    public boolean isLanAllowed() {
        return allowLan;
    }

    public synchronized void start() {
        if (running) return;
        error = null;
        try {
            ServerSocket socket = null;
            String host = allowLan ? "0.0.0.0" : "127.0.0.1";
            for (int p = FIRST_PORT; p <= LAST_PORT && socket == null; p++) {
                try {
                    socket = new ServerSocket(p, 8, InetAddress.getByName(host));
                    port = p;
                } catch (Exception ignored) {
                    // Port is busy. Try the next one.
                }
            }
            if (socket == null) {
                error = "No free port in " + FIRST_PORT + "-" + LAST_PORT;
                return;
            }
            serverSocket = socket;
            running = true;
            thread = new Thread(this::loop, "ForkbenchMcp");
            thread.setDaemon(true);
            thread.start();
        } catch (Exception e) {
            error = String.valueOf(e.getMessage());
        }
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (Exception ignored) {}
            serverSocket = null;
        }
        port = -1;
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        return port;
    }

    public String getError() {
        return error;
    }

    private void loop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                try {
                    handle(client);
                } catch (Exception e) {
                    error = String.valueOf(e.getMessage());
                } finally {
                    try {
                        client.close();
                    } catch (Exception ignored) {}
                }
            } catch (Exception e) {
                if (running) error = String.valueOf(e.getMessage());
            }
        }
    }

    private void handle(Socket socket) throws Exception {
        socket.setSoTimeout(15000);
        InputStream in = new BufferedInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();

        String requestLine = readLine(in);
        if (requestLine == null || requestLine.isEmpty()) return;
        String[] parts = requestLine.split(" ");
        if (parts.length < 2) return;
        String method = parts[0].toUpperCase(Locale.ROOT);
        String path = parts[1];
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);

        int contentLength = 0;
        String accept = "";
        String header;
        while ((header = readLine(in)) != null && !header.isEmpty()) {
            int colon = header.indexOf(':');
            if (colon <= 0) continue;
            String key = header.substring(0, colon).trim();
            String value = header.substring(colon + 1).trim();
            if (key.equalsIgnoreCase("Content-Length")) {
                try {
                    contentLength = Integer.parseInt(value);
                } catch (Exception ignored) {}
            } else if (key.equalsIgnoreCase("Accept")) {
                accept = value.toLowerCase(Locale.ROOT);
            }
        }

        byte[] body = new byte[0];
        if (contentLength > 0) {
            if (contentLength > MAX_BODY) {
                writeJson(out, 413, rpcError(null, -32600, "Request too large").toString(), null);
                return;
            }
            body = readFully(in, contentLength);
        }

        if (method.equals("OPTIONS")) {
            writeEmpty(out, 204);
            return;
        }

        if (path.equals("/") && method.equals("GET")) {
            if (accept.contains("text/html")) {
                writeHtml(out, 200, infoPage());
            } else {
                JSONObject info = new JSONObject();
                info.put("name", "forkbench-android");
                info.put("mcp", "/mcp");
                info.put("transport", "streamable-http");
                info.put("auth", "none");
                writeJson(out, 200, info.toString(), null);
            }
            return;
        }

        if (path.equals("/mcp")) {
            if (method.equals("POST")) {
                handleMcp(new String(body, StandardCharsets.UTF_8), out, accept);
            } else if (method.equals("DELETE")) {
                writeEmpty(out, 200);
            } else if (method.equals("GET")) {
                if (accept.contains("text/event-stream") && !accept.contains("text/html")
                        && !accept.contains("application/json") && !accept.contains("*/*")) {
                    // No server-initiated stream. The spec allows 405 for GET.
                    writeEmpty(out, 405);
                } else if (accept.contains("text/html")) {
                    writeHtml(out, 200, infoPage());
                } else {
                    JSONObject info = new JSONObject();
                    info.put("name", "forkbench-android");
                    info.put("transport", "streamable-http");
                    info.put("auth", "none");
                    info.put("message", "POST JSON-RPC to this address. No login needed.");
                    writeJson(out, 200, info.toString(), null);
                }
            } else {
                writeEmpty(out, 405);
            }
            return;
        }

        writeJson(out, 404, new JSONObject().put("error", "Not found").toString(), null);
    }

    private String infoPage() {
        String address = "http://127.0.0.1:" + (port > 0 ? port : FIRST_PORT) + "/mcp";
        return "<!doctype html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>Forkbench MCP</title></head>" +
                "<body style=\"background:#121418;color:#E6E8EB;font-family:sans-serif;padding:24px;line-height:1.5\">" +
                "<h2>Forkbench MCP server is running</h2>" +
                "<p>This is a Streamable HTTP MCP endpoint. No login is needed.</p>" +
                "<p>MCP address:<br><code>" + address + "</code></p>" +
                "<p>Send JSON-RPC with HTTP POST to this address. An AI client on this device can " +
                "connect to it. Keep the Forkbench app open while the client is connected.</p>" +
                "<p>In the browser you only see this page. That is normal.</p>" +
                "</body></html>";
    }

    private void handleMcp(String body, OutputStream out, String accept) throws Exception {
        boolean wantsSse = accept.contains("text/event-stream") && !accept.contains("application/json") && !accept.contains("*/*");
        String trimmed = body == null ? "" : body.trim();
        if (trimmed.isEmpty()) {
            writeJson(out, 200, rpcError(null, -32700, "Parse error").toString(), null);
            return;
        }
        if (trimmed.startsWith("[")) {
            JSONArray batch;
            try {
                batch = new JSONArray(trimmed);
            } catch (Exception e) {
                writeJson(out, 200, rpcError(null, -32700, "Parse error").toString(), null);
                return;
            }
            JSONArray results = new JSONArray();
            for (int i = 0; i < batch.length(); i++) {
                JSONObject item = batch.optJSONObject(i);
                if (item == null) {
                    results.put(rpcError(null, -32600, "Invalid request"));
                    continue;
                }
                JSONObject r = processRpc(item);
                if (r != null) results.put(r);
            }
            if (results.length() == 0) {
                writeEmpty(out, 202);
                return;
            }
            String payload = results.toString();
            if (wantsSse) writeSse(out, payload, null);
            else writeJson(out, 200, payload, null);
            return;
        }

        JSONObject req;
        try {
            req = new JSONObject(trimmed);
        } catch (Exception e) {
            writeJson(out, 200, rpcError(null, -32700, "Parse error").toString(), null);
            return;
        }

        JSONObject resp = processRpc(req);
        if (resp == null) {
            writeEmpty(out, 202);
            return;
        }
        String sessionId = null;
        if ("initialize".equals(req.optString("method", ""))) {
            sessionId = UUID.randomUUID().toString();
            resp.put("jsonrpc", "2.0");
        }
        if (wantsSse) writeSse(out, resp.toString(), sessionId);
        else writeJson(out, 200, resp.toString(), sessionId);
    }

    /** Returns the JSON-RPC response, or null for a notification. */
    private JSONObject processRpc(JSONObject req) throws Exception {
        String method = req.optString("method", "");
        boolean isNotification = !req.has("id");
        if (isNotification || method.startsWith("notifications/")) return null;

        Object id = req.opt("id");
        JSONObject params = req.optJSONObject("params") != null ? req.optJSONObject("params") : new JSONObject();
        JSONObject result;
        try {
            if (method.equals("initialize")) {
                String requested = params.optString("protocolVersion", "");
                result = new JSONObject();
                result.put("protocolVersion", requested.isEmpty() ? PROTOCOL_VERSION : requested);
                result.put("capabilities", new JSONObject().put("tools", new JSONObject().put("listChanged", false)));
                result.put("serverInfo", new JSONObject().put("name", "forkbench-android").put("version", "1.0.0"));
                result.put("instructions", "Forkbench (Blockbench) on Android. Use the tools to read and change the open 3D model.");
            } else if (method.equals("ping")) {
                result = new JSONObject();
            } else if (method.equals("tools/list")) {
                result = new JSONObject().put("tools", new JSONArray(TOOLS_JSON));
            } else if (method.equals("tools/call")) {
                result = callTool(params);
            } else if (method.equals("resources/list")) {
                result = new JSONObject().put("resources", new JSONArray());
            } else if (method.equals("prompts/list")) {
                result = new JSONObject().put("prompts", new JSONArray());
            } else {
                return rpcError(id, -32601, "Method not found: " + method);
            }
        } catch (Exception e) {
            return rpcError(id, -32603, String.valueOf(e.getMessage()));
        }

        JSONObject resp = new JSONObject();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    private JSONObject callTool(JSONObject params) throws Exception {
        String name = params.optString("name", "");
        JSONObject args = params.optJSONObject("arguments") != null ? params.optJSONObject("arguments") : new JSONObject();
        String script = toolScript(name, args.toString());
        if (script == null) return toolError("Unknown tool: " + name);

        String raw = jsRunner.run(script);
        if (raw == null) return toolError("Forkbench is not ready. Open the app and try again.");

        String text = raw;
        boolean isError = false;
        try {
            JSONObject obj = new JSONObject(raw);
            if (obj.has("error")) {
                isError = true;
                text = obj.optString("error", "Unknown error");
            }
        } catch (Exception ignored) {}

        JSONObject res = new JSONObject();
        res.put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", text)));
        if (isError) res.put("isError", true);
        return res;
    }

    private static JSONObject toolError(String message) throws Exception {
        JSONObject res = new JSONObject();
        res.put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", message)));
        res.put("isError", true);
        return res;
    }

    private static JSONObject rpcError(Object id, int code, String message) throws Exception {
        JSONObject err = new JSONObject().put("code", code).put("message", message);
        JSONObject resp = new JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", err);
        return resp;
    }

    private static String toolScript(String name, String args) {
        switch (name) {
            case "get_project_info":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        return JSON.stringify({
                          name: Project.name || '',
                          format: (typeof Format !== 'undefined' && Format) ? Format.id : '',
                          mode: (typeof Mode !== 'undefined' && Mode) ? Mode.id : '',
                          cubes: Cube.all.length,
                          groups: Group.all.length,
                          textures: Texture.all.length,
                          selected: Cube.selected.map(function(c){ return c.name || c.uuid; }),
                          selected_groups: Group.multi_selected.map(function(g){ return g.name; })
                        });
                        """);
            case "list_elements":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        var type = (a && a.type) || 'cube';
                        var out = {};
                        if (type === 'cube' || type === 'all') {
                          out.cubes = Cube.all.map(function(c){
                            return {uuid: c.uuid, name: c.name, from: c.from.slice(), to: c.to.slice(), origin: c.origin.slice(),
                              rotation: c.rotation.slice(), color: c.color, visible: c.visibility, selected: !!c.selected,
                              parent: c.parent ? c.parent.name : null};
                          });
                        }
                        if (type === 'group' || type === 'all') {
                          out.groups = Group.all.map(function(g){
                            return {uuid: g.uuid, name: g.name, origin: g.origin.slice(), rotation: g.rotation.slice(),
                              selected: !!g.selected, parent: g.parent ? g.parent.name : null};
                          });
                        }
                        out.selected = Cube.selected.map(function(c){ return c.name || c.uuid; });
                        return JSON.stringify(out);
                        """);
            case "create_cube":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        if (typeof Modes !== 'undefined' && !Modes.edit) throw new Error('Switch to Edit mode first');
                        var size = (Array.isArray(a.size) && a.size.length === 3) ? a.size : [1, 1, 1];
                        var pos = (Array.isArray(a.position) && a.position.length === 3) ? a.position : [0, 0, 0];
                        Undo.initEdit({outliner: true, elements: [], selection: true});
                        var cube = new Cube({
                          name: a.name || 'cube',
                          from: pos.slice(),
                          to: [pos[0] + size[0], pos[1] + size[1], pos[2] + size[2]]
                        }).init();
                        if (typeof a.color === 'number') cube.color = a.color;
                        if (!cube.box_uv) cube.mapAutoUV();
                        unselectAllElements();
                        cube.select();
                        Canvas.updateView({elements: [cube], element_aspects: {transform: true, geometry: true, faces: true}});
                        Undo.finishEdit('MCP: add cube', {outliner: true, elements: [cube], selection: true});
                        Blockbench.dispatchEvent('add_cube', {object: cube});
                        return JSON.stringify({ok: true, cube: {uuid: cube.uuid, name: cube.name, from: cube.from.slice(), to: cube.to.slice()}});
                        """);
            case "update_cube":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        var cube = null;
                        if (a.uuid) cube = Cube.all.find(function(c){ return c.uuid === a.uuid; });
                        if (!cube && a.name) cube = Cube.all.find(function(c){ return c.name === a.name; });
                        if (!cube) throw new Error('Cube not found: ' + (a.name || a.uuid || '(no name)'));
                        Undo.initEdit({elements: [cube]});
                        if (typeof a.newName === 'string' && a.newName) cube.name = a.newName;
                        if (Array.isArray(a.size) && a.size.length === 3) {
                          cube.to[0] = cube.from[0] + a.size[0];
                          cube.to[1] = cube.from[1] + a.size[1];
                          cube.to[2] = cube.from[2] + a.size[2];
                        }
                        if (Array.isArray(a.position) && a.position.length === 3) {
                          var sx = cube.to[0] - cube.from[0], sy = cube.to[1] - cube.from[1], sz = cube.to[2] - cube.from[2];
                          cube.from = [a.position[0], a.position[1], a.position[2]];
                          cube.to = [a.position[0] + sx, a.position[1] + sy, a.position[2] + sz];
                        }
                        if (Array.isArray(a.rotation) && a.rotation.length === 3) cube.rotation = [a.rotation[0], a.rotation[1], a.rotation[2]];
                        if (Array.isArray(a.origin) && a.origin.length === 3) cube.origin = [a.origin[0], a.origin[1], a.origin[2]];
                        if (typeof a.color === 'number') cube.color = a.color;
                        if (typeof a.visible === 'boolean') cube.visibility = a.visible;
                        Canvas.updateView({elements: [cube], element_aspects: {transform: true, geometry: true, faces: true}});
                        Undo.finishEdit('MCP: update cube', {elements: [cube]});
                        return JSON.stringify({ok: true, cube: {uuid: cube.uuid, name: cube.name, from: cube.from.slice(), to: cube.to.slice()}});
                        """);
            case "select_elements":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        var names = (Array.isArray(a.names) && a.names.length) ? a.names : [];
                        if (!names.length) throw new Error('Provide at least one name or uuid');
                        unselectAllElements();
                        var picked = [];
                        names.forEach(function(n){
                          var c = Cube.all.find(function(x){ return x.uuid === n || x.name === n; });
                          if (c) { c.select(); picked.push(c.name || c.uuid); }
                        });
                        Canvas.updateView({elements: Cube.all, element_aspects: {transform: true}});
                        return JSON.stringify({selected: picked});
                        """);
            case "delete_elements":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        var names = (Array.isArray(a.names) && a.names.length) ? a.names : [];
                        var targets = [];
                        if (names.length) {
                          names.forEach(function(n){
                            var c = Cube.all.find(function(x){ return x.uuid === n || x.name === n; });
                            if (c && targets.indexOf(c) < 0) targets.push(c);
                          });
                        } else {
                          targets = Cube.selected.slice();
                        }
                        if (!targets.length) throw new Error('No cube found or selected to delete');
                        var deleted = targets.map(function(t){ return t.name || t.uuid; });
                        Undo.initEdit({outliner: true, elements: targets.slice(), selection: true});
                        targets.forEach(function(el){ el.remove(); });
                        Canvas.updateView({elements: Cube.all, element_aspects: {transform: true, geometry: true, faces: true}});
                        Undo.finishEdit('MCP: delete cubes', {outliner: true, elements: targets.slice(), selection: true});
                        return JSON.stringify({deleted: deleted});
                        """);
            case "list_textures":
                return wrap(args, """
                        if (!window.Blockbench || !window.Project) throw new Error('The model editor is not ready');
                        return JSON.stringify({textures: Texture.all.map(function(t){
                          return {uuid: t.uuid, name: t.name, width: t.width, height: t.height, selected: !!t.selected};
                        })});
                        """);
            default:
                return null;
        }
    }

    private static String wrap(String args, String body) {
        return "(function(){try{var a=" + args + ";" + body +
                "}catch(e){return JSON.stringify({error:String(e&&e.message||e)});}})()";
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
            if (buf.size() > 65536) throw new IllegalStateException("Header line too long");
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readFully(InputStream in, int length) throws Exception {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(data, offset, length - offset);
            if (read == -1) break;
            offset += read;
        }
        if (offset == length) return data;
        byte[] trimmed = new byte[offset];
        System.arraycopy(data, 0, trimmed, 0, offset);
        return trimmed;
    }

    private static final String CORS_HEADERS =
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Expose-Headers: Mcp-Session-Id\r\n" +
            "Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, Accept, Mcp-Session-Id, Mcp-Protocol-Version, Authorization\r\n";

    private static void writeJson(OutputStream out, int status, String json, String sessionId) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + statusText(status) + "\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: " + body.length + "\r\n" +
                (sessionId != null ? "Mcp-Session-Id: " + sessionId + "\r\n" : "") +
                "Connection: close\r\n" +
                CORS_HEADERS +
                "\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static void writeSse(OutputStream out, String json, String sessionId) throws Exception {
        String event = "event: message\ndata: " + json.replace("\n", " ") + "\n\n";
        byte[] body = event.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream; charset=utf-8\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Content-Length: " + body.length + "\r\n" +
                (sessionId != null ? "Mcp-Session-Id: " + sessionId + "\r\n" : "") +
                "Connection: close\r\n" +
                CORS_HEADERS +
                "\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static void writeHtml(OutputStream out, int status, String html) throws Exception {
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + statusText(status) + "\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: " + body.length + "\r\n" +
                "Connection: close\r\n" +
                "\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static void writeEmpty(OutputStream out, int status) throws Exception {
        String head = "HTTP/1.1 " + status + " " + statusText(status) + "\r\n" +
                "Content-Length: 0\r\n" +
                "Connection: close\r\n" +
                CORS_HEADERS +
                "\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String statusText(int status) {
        switch (status) {
            case 200: return "OK";
            case 202: return "Accepted";
            case 204: return "No Content";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 413: return "Payload Too Large";
            default: return "OK";
        }
    }
}
