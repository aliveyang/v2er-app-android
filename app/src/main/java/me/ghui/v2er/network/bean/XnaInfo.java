package me.ghui.v2er.network.bean;

import java.io.Serializable;
import java.util.List;

import me.ghui.fruit.Attrs;
import me.ghui.fruit.annotations.Pick;

/**
 * V2EX VXNA aggregated feed.
 * https://v2ex.com/xna
 */
@Pick("div#Wrapper")
public class XnaInfo extends BaseInfo {

    public static final int PAGE_SIZE = 50;

    @Pick("div.xna-entry")
    private List<Item> items;

    public List<Item> getItems() {
        return items;
    }

    public void setItems(List<Item> items) {
        this.items = items;
    }

    public boolean hasMore() {
        return items != null && items.size() >= PAGE_SIZE;
    }

    @Override
    public boolean isValid() {
        return items != null;
    }

    public static class Item implements Serializable {
        @Pick(value = "div.xna-entry-avatar-container img.avatar", attr = Attrs.SRC)
        private String avatar;
        @Pick("div.xna-entry-title a.topic-link")
        private String title;
        @Pick(value = "div.xna-entry-title a.topic-link", attr = Attrs.HREF)
        private String link;
        @Pick("span.xna-entry-source a")
        private String source;
        @Pick("span.xna-source-author a")
        private String author;
        @Pick("span.xna-entry-date")
        private String time;

        public String getAvatar() {
            return avatar;
        }

        public String getTitle() {
            return title;
        }

        public String getLink() {
            return link;
        }

        public String getSource() {
            return source;
        }

        public String getAuthor() {
            return author;
        }

        public String getTime() {
            return time;
        }
    }
}
