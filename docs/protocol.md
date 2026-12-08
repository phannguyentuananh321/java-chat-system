# AP-Protocol and its devkit

AP-Protocol is the text protocol that client and server use over raw TCP (`java.net.Socket`).
The devkit lives in `common/` under `edu.hcmus.chat.common.protocol`, so both apps and the server can use it.

## Wire format

Every frame is a start line, header lines, a blank line, then the body.
All text is UTF-8, and every line ends with `\r\n`.

```
AP-1.0 <start line>\r\n
-Name: Value\r\n
-Body-Length: <bytes>\r\n
\r\n
<body>
```

| Frame | Start line | Direction |
|---|---|---|
| Request | `AP-1.0 GET /route` or `AP-1.0 SEND /route` | client to server |
| Response | `AP-1.0 200-OK`, `AP-1.0 404-NotFound`, ... | server to client, one per request, in order |
| Event | `AP-1.0 EVENT message.new` | server to client's event listener, one-way |

Rules:
- `Body-Length` is the body size in **bytes**. When it's missing or 0, there's no body. The writer sets it for you.
- `GET` only reads. `SEND` changes something.
- Bodies are JSON.
- Status codes are HTTP's numbers. An error's reason goes in the body as `{"message": "..."}`.
- One request at a time per connection, so there are no request ids.
- Login state belongs to the connection: a handler stores the user id in the session.

## Event channel

1. The client opens a listener on a free port and makes a random secret.
2. It sends `SEND /events/register` with `-Event-Port` and `-Event-Secret` headers.
3. The server connects back to that port, at the IP the request came from.
   - Connection works: the server answers `200`.
   - Connection fails: the server answers `502`, with the reason.
4. Every event carries `-Event-Secret`. The client drops events without the right secret and closes that connection.
   Because of the secret, any server-side service can send events, not only the server that took the register request.

Windows Firewall may ask to "allow access" the first time a user app opens its listener. Allow it, or registration fails.

## Layers

```
ApConnection        Receiver/Sender      socket, send/receive whole frames
ApFrameReader/Writer Parser/Serializer   bytes <-> ApRequest / ApResponse / ApEvent
ApDispatcher        Dispatcher           "<action> <route>" -> handler function
ApJson              Serializer/Deser.    JSON body <-> Java object (Gson; records and LocalDate ok)
ApHandler           Handler              (context, body) -> result
```

`ApServer`, `ApClient` and `ApEventListener` / `ApEventSender` wire these layers together.

## Server: register functions, start

```java
ApDispatcher dispatcher = new ApDispatcher();

dispatcher.send("/auth/login", LoginBody.class, (ctx, body) -> {
    User user = authService.login(body.username(), body.password());   // throws if wrong
    ctx.session().set("userId", user.userId());
    return new LoginResult(user.userId(), user.fullName());            // -> 200 + JSON
});

dispatcher.get("/friends", (ctx, none) -> {
    Integer userId = ctx.session().get("userId");
    if (userId == null) throw ApException.unauthorized("Vui lòng đăng nhập");
    return friendService.getFriends(userId);
});

ApServer server = new ApServer(8888, dispatcher)
        .canRegisterEvents(session -> session.get("userId") != null)
        .onDisconnect(session -> presence.markOffline(session));
server.start();
```

What a handler can do:
- **Return a value.** It becomes the JSON body of a `200`. Returning `null` gives a `200` with no body.
- **Throw `ApException.badRequest/unauthorized/forbidden/notFound/conflict(msg)`.** The client gets that status and message.
- **Throw anything else.** The client gets a `500` "Server error", and the stack trace is printed on the server.
- Bad JSON in the request gets a `400`. An unknown route gets a `404`.

To push an event to an online user, find their session and use its sender:

```java
for (ApSession s : server.sessions()) {
    if (Integer.valueOf(bobId).equals(s.get("userId")) && s.eventSender() != null) {
        s.eventSender().send("message.new", new MessageEvent(...));
    }
}
```

## Client: requests and events

```java
ApClient client = ApClient.connect(host, port);           // from config.properties
try {
    LoginResult me = client.send("/auth/login", new LoginBody(u, p), LoginResult.class);
    Friend[] friends = client.get("/friends", Friend[].class);
} catch (ApException e) {
    showError(e.getMessage());                             // the server's reason
}

ApEventListener events = new ApEventListener()
        .on("message.new", MessageEvent.class, msg ->
                SwingUtilities.invokeLater(() -> chatPanel.addMessage(msg)))
        .onConnectionLost(() -> SwingUtilities.invokeLater(this::showOffline));
client.registerEvents(events);                             // after login
```

- Client calls block, so run them in a `SwingWorker`, not on the Swing thread.
- Event handlers run on the listener's own thread, so wrap UI updates in `invokeLater`.
- For a list result, ask for an array type (`Friend[].class`).
- For an action with nothing to read back, use `Void.class`.
