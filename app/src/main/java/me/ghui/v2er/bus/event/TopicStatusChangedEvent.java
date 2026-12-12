package me.ghui.v2er.bus.event;

public class TopicStatusChangedEvent {
    public final String topicId;
    public final boolean starred;
    public final boolean ignored;

    public TopicStatusChangedEvent(String topicId, boolean starred, boolean ignored) {
        this.topicId = topicId;
        this.starred = starred;
        this.ignored = ignored;
    }
}
