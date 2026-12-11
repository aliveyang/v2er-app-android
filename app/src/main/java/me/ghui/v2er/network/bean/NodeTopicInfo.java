package me.ghui.v2er.network.bean;

import android.text.TextUtils;

import java.io.Serializable;
import java.util.List;

import me.ghui.fruit.Attrs;
import me.ghui.fruit.annotations.Pick;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.network.Constants;
import me.ghui.v2er.util.UriUtils;
import me.ghui.v2er.util.L;

/**
 * Created by ghui on 27/05/2017.
 * https://www.v2ex.com/go/python
 */

@Pick("div#Wrapper")
public class NodeTopicInfo extends BaseInfo {

    @Pick("span.topic-count strong")
    private String totalCountRaw; // Raw topic count string from HTML (may contain thousand separators)
    @Pick(value = "a[href*=favorite/] ", attr = Attrs.HREF)
    private String favoriteLink;
    @Pick("div.box div.cell:has(table)")
    private List<Item> items;

    public void setItems(List<Item> items) {
        this.items = items;
    }

    public int getTotal() {
        if (totalCountRaw == null || totalCountRaw.isEmpty()) {
            return 0;
        }

        try {
            // Remove thousand separators (commas) and any other non-numeric characters
            String cleanedNumber = totalCountRaw.replaceAll("[^0-9]", "");
            return Integer.parseInt(cleanedNumber);
        } catch (NumberFormatException e) {
            L.e("Failed to parse topic count: " + totalCountRaw + ", error: " + e.getMessage());
            return 0;
        }
    }

    public List<Item> getItems() {
        return items;
    }

    public String getFavoriteLink() {
        return Constants.BASE_URL + favoriteLink;
    }

    public boolean hasStared() {
        return Check.notEmpty(favoriteLink) && favoriteLink.contains("/unfavorite/node/");
    }

    public void updateStarStatus(boolean isStared) {
        if (isStared) {
            favoriteLink = favoriteLink.replace("/favorite/", "/unfavorite/");
        } else {
            favoriteLink = favoriteLink.replace("/unfavorite/", "/favorite/");
        }
    }

    public String getOnce() {
        if (Check.notEmpty(favoriteLink)) {
            return UriUtils.getParamValue(favoriteLink, "once");
        }
        return null;
    }

    @Override
    public String toString() {
        return "NodeTopicInfo{" +
                "favoriteLink=" + favoriteLink +
                ",total=" + totalCountRaw +
                ", items=" + items +
                '}';
    }

    @Override
    public boolean isValid() {
        return items != null;
    }

    public static class Item implements Serializable {
        @Pick(value = "img.avatar", attr = Attrs.SRC)
        private String avatar;
        @Pick("span.item_title")
        private String title;
        @Pick("span.small.fade strong, span.topic_info strong")
        private String userName;
        @Pick(value = "span.small.fade, span.topic_info span", attr = Attrs.OWN_TEXT)
        private String time;
        @Pick("a[class^=count_]")
        private int commentNum;
        @Pick(value = "span.item_title a", attr = Attrs.HREF)
        private String topicLink;

        public String getTopicLink() {
            return topicLink;
        }

        public String getAvatar() {
            if (!TextUtils.isEmpty(avatar) && avatar.startsWith("http")) {
                return avatar;
            }
            return Constants.HTTPS_SCHEME + avatar;
        }

        public String getTitle() {
            return title;
        }

        public String getUserName() {
            return userName;
        }

        public int getCommentNum() {
            return commentNum;
        }

        public String getTime() {
            if (time == null) return null;
            int divider = time.lastIndexOf('•');
            return divider >= 0 ? time.substring(divider + 1).trim() : time.trim();
        }
    }
}
