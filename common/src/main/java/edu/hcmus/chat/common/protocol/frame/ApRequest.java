package edu.hcmus.chat.common.protocol.frame;

/**
 * "AP-1.0 &lt;GET|SEND&gt; &lt;route&gt;" plus headers and body.
 */
public class ApRequest extends ApFrame {

    private final ApAction action;
    private final String route;

    public ApRequest(ApAction action, String route) {
        if (action == null) {
            throw new IllegalArgumentException("Action is required");
        }
        if (route == null || !route.startsWith("/") || route.contains(" ") || route.contains("\r") || route.contains("\n")) {
            throw new IllegalArgumentException("Route must start with '/' and have no spaces: " + route);
        }
        this.action = action;
        this.route = route;
    }

    public ApAction action() {
        return action;
    }

    public String route() {
        return route;
    }

    @Override
    public String startLineContent() {
        return action.name() + " " + route;
    }
}
