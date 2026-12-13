/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.content.Context;
import android.view.Menu;
import android.view.View;
import android.widget.PopupMenu;

import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import org.robolectric.RuntimeEnvironment;

import java.util.Collections;

/** Block in a post's menu for the tests outside its package, like the paused-hooks probes. */
public final class PostBlockForTests {
    private PostBlockForTests() {
    }

    /** Fills a post's menu for a post one person posted, signed in as someone else, and says whether the row went in. */
    public static boolean addsARow() {
        Context context = RuntimeEnvironment.getApplication();
        PostBlock.Sessions was = PostBlock.sessions;
        PostBlock.sessions = forContext -> new CommentBlockTest.ParcelSession("100004321");
        try {
            GraphQLStory post = new GraphQLStory();
            post.with("actors", Collections.singletonList(new TreeJNI("User").with("id", "1234567890").with("name", "Sam")));
            Menu menu = new PopupMenu(context, new View(context)).getMenu();
            PostBlock.add(menu, new View(context), post, CommentBlockTest.Helper.class, CommentBlockTest.Profile.class,
                    CommentBlockTest.Source.class);
            return menu.size() > 0;
        } finally {
            PostBlock.sessions = was;
        }
    }
}
