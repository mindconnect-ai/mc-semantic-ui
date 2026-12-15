package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiList;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiScrollPane;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.Topic;
import ai.mindconnect.ui.stateful.UiEvent;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A chat that shows how push works: every tab on {@code /chat} listens to
 * {@link #MESSAGES}; a post — from any tab, or from a server thread — is
 * published, each tab's stream gets a trigger, the tab asks for its
 * difference, and the new message arrives as one appended list item. The
 * status line and the push counter say how the last change came in.
 *
 * <p>The messages are {@code transient}, read in {@link #beforeRender}; the
 * model stores only which of them the tab shows — the id of the newest,
 * {@code shownUpTo}, and the last {@link #SHOWN} before it. Storing the
 * messages would grow the state with every post, past the 4 KB packet when
 * the client keeps it. Reading simply the newest would make the page the tab
 * has impossible to render again once someone posted, so with the state in
 * the client every push would answer with the whole page, and a whole page
 * drops what the user had typed and not sent yet. With {@code shownUpTo} the
 * old page renders again exactly, in both state locations, and the topic's
 * listener moves it on — that move is the difference the push brings.
 *
 * <p>The form shows a {@link Draft}: the name stays, the text is the part
 * that is sent. Send writes a new draft with the name and no text, so a valid
 * send clears the text field; a send without text puts a message on it. The
 * topic's listener also runs when the page is shown again (a reload), so a
 * reload after news counts as one push received.
 */
@SuiRoute("/chat")
public class ChatPage extends SuiView<ChatPage.Model> {

    /** What a posted message is published as. */
    public static final Topic MESSAGES = Topic.of("chat-messages");
    /** How many messages a tab shows. */
    static final int SHOWN = 50;

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    /** Who writes and what: the name stays from send to send, the text is cleared. */
    public record Draft(String author, String text) {
    }

    static final FormField<Draft, String> AUTHOR = FormField.text("author", "Your name", Draft::author)
            .required("Say who you are.").maxLength(30);
    /** Enter sends, Shift+Enter starts a new line. */
    static final FormField<Draft, String> TEXT = FormField.textarea("text", "Message", Draft::text)
            .required("Type a message first.").maxLength(500).customize(UiField::submitOnEnter);
    static final FormBinding<Draft> MESSAGE_FORM = FormBinding.ofRecord(Draft.class, AUTHOR, TEXT);

    public static class Model {
        Draft draft;
        long shownUpTo;
        int pushesReceived;
        String lastUpdate;
        transient List<ChatMessage> messages;
    }

    private final ChatService chat;

    public ChatPage(ChatService chat) {
        this.chat = chat;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.draft = new Draft("Guest " + ThreadLocalRandom.current().nextInt(100, 1000), null);
        model.shownUpTo = chat.newestId();
        model.lastUpdate = "page opened at " + now();
        return model;
    }

    @Override
    protected void beforeRender(Model model) {
        model.messages = chat.latest(model.shownUpTo, SHOWN);
    }

    @Override
    protected UiNode render(Model model) {
        title("Chat · stateful Spring demo");
        on(MESSAGES, () -> {
            model.pushesReceived++;
            long newest = chat.newestId();
            if (newest > model.shownUpTo) {
                model.shownUpTo = newest;
                model.lastUpdate = "by push at " + now();
            }
        });

        UiList messages = UiList.of("messages", "Messages");
        model.messages.forEach(message -> messages.item(
                UiList.Item.of("message-" + message.id(), message.author() + ": " + message.text())
                        .description(CLOCK.format(message.time()))));

        return UiStack.of(
                UiStack.of(UiLink.of("home", "/", "Home"), UiLink.of("customers", "/customers", "Customers"))
                        .direction(UiStack.Direction.HORIZONTAL),
                UiText.of("Open this page in two browsers and write in one: the other shows the message without a click."),
                UiText.of("status", "Last update: " + model.lastUpdate + " · pushes received: " + model.pushesReceived),
                UiScrollPane.of("message-pane", messages).maxHeight("22rem").stickToLatest(true),
                form(MESSAGE_FORM, model.draft)
                        .action(on(UiAction.primary("Send")).click(e -> send(model, e))),
                on(UiAction.secondary("Post from the server in 3 seconds")).click(e -> {
                    chat.postFromServerIn(Duration.ofSeconds(3));
                    model.lastUpdate = "asked the server at " + now() + " to post in 3 seconds";
                }));
    }

    private void send(Model model, UiEvent e) {
        MESSAGE_FORM.writeRecordIfValid(e, model.draft).ifPresent(sent -> {
            chat.post(sent.author(), sent.text());
            model.draft = new Draft(sent.author(), null);
            model.shownUpTo = chat.newestId();
            model.lastUpdate = "by your own click at " + now();
        });
    }

    private static String now() {
        return CLOCK.format(Instant.now());
    }
}
