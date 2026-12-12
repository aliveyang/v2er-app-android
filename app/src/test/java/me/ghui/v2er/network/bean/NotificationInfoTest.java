package me.ghui.v2er.network.bean;

import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;

public class NotificationInfoTest {

    @Test
    public void missingTitleFallsBackInsteadOfNull() throws Exception {
        NotificationInfo.Reply reply = new NotificationInfo.Reply();
        set(reply, "name", "clevo");
        assertEquals("有新的提醒", reply.getTitle());
    }

    @Test
    public void titleRemovesUserNamePrefix() throws Exception {
        NotificationInfo.Reply reply = new NotificationInfo.Reply();
        set(reply, "name", "clevo");
        set(reply, "title", "clevo 感谢了你在主题里的回复");
        assertEquals("感谢了你在主题里的回复", reply.getTitle());
    }

    private static void set(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
