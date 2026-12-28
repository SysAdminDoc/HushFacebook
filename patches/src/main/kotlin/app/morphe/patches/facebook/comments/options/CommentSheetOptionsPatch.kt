/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.comments.summaries.POST_SOCKET
import app.morphe.patches.facebook.comments.summaries.PluginSocket
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.comments.summaries.isNameTable
import app.morphe.patches.facebook.comments.summaries.switchKeys
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.addressed
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.refresh.enumConstant
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.reels.gesture.COMPOSER_ACTION
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val PATCH = "Comment sheet options"

/** The name the comment box's attachment button socket gives itself, in the method that goes through its plugins. */
internal const val BUTTON_SOCKET = "CommentComposerAttachmentButtonSocket"

/** The comment box's GIF button, a kept class name the socket's name table loads. */
internal const val GIF_BUTTON =
    "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.gif.GifAttachmentButtonPlugin"

/** The comment box's sticker button, in the same name table. */
internal const val STICKER_BUTTON =
    "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.sticker.StickerAttachmentButtonPlugin"

/** What the comment box a post page opens with names itself in the constructor that builds it (#344). */
internal const val COMMENT_BOX_INIT = "SingleLineCommentComposerView.init"

/** The View calls that set a background, as the comment box's constructor makes them. */
internal val BACKGROUND_SETTERS = setOf("setBackground", "setBackgroundResource", "setBackgroundDrawable")

/** The name the socket over the comment box's text field gives itself, in its render (#290). */
internal const val PRE_INPUT_SOCKET = "CommentComposerPreInputContentSocket"

/** The row of emoji over the comment box, a kept class name the same render loads. */
internal const val EMOJI_ROW =
    "com.facebook.feedback.comments.plugins.commentcomposerpreinput.conversationguide.ConversationGuidePlugin"

/** Meta AI's suggestion pills, the socket's other plugin, a kept class its applies check calls. */
internal const val META_AI_PILLS =
    "Lcom/facebook/feedback/comments/plugins/commentcomposerpreinput/metaaisuggestionpills/MetaAISuggestionPillsPlugin;"

/** The name the comment bar under a video in the full-screen viewer gives its sticker button, where it builds it. */
internal const val VIEWER_STICKER = "FbShortsComposerAttachmentComponentSpec_STICKER"

/** The name the same bar gives its GIF button, up to 584. */
internal const val VIEWER_GIF = "FbShortsComposerAttachmentComponentSpec_GIF"

/**
 * The flyout composer action the same bar hands its GIF button's builder, a constant of the kept
 * enum [COMPOSER_ACTION]. 585 names that button by a string resource instead of [VIEWER_GIF].
 */
internal const val VIEWER_GIF_ACTION = "GIF_PICKER"

/** The transition key the whole of that bar, the Add a comment box and its buttons, is laid out under, in its render. */
internal const val VIDEO_COMMENT_BAR = "comment_bar_layout_transition_key"

/** The name the socket under a post's comments gives itself, in the methods that go through its plugins. */
internal const val BOTTOM_SOCKET = "FeedbackSurfaceBottomContentSocket"

/** The Related groups list under a group post's comments, a kept class name the socket's name table loads. */
internal const val RELATED_GROUPS =
    "com.facebook.feedback.comments.plugins.bottomcontent.impl.relatedgroups.RelatedGroupsPlugin"

/**
 * The few comments a feed post shows under its buttons, a kept class name the name table of the
 * socket under those buttons ([POST_SOCKET]) loads, next to Meta AI's inline summary (#253).
 */
internal const val INLINE_COMMENTS =
    "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentwithreactivex.InlineCommentWithReactiveXPlugin"

/** The same inline comments picked by how long the post stayed on screen, in the same name table. */
internal const val INLINE_COMMENTS_DWELL_TIME =
    "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentwithdwelltime.InlineCommentWithDwellTimePlugin"

/** The same inline comments ranked on the phone, in the same name table. */
internal const val INLINE_COMMENTS_CLIENT_RANKING =
    "com.facebook.feed.plugins.belowufifooter.impl.inlinecommentwithclientranking.InlineCommentWithClientRankingPlugin"

/** The plugin that builds the thumbs-down under a comment, next to Like, a kept class (#241). */
internal const val COMMENT_DOWNVOTE =
    "Lcom/facebook/feedback/comments/plugins/commentufi/commentsdownvote/CommentsUFIInlineDownvotePlugin;"

/** The plugin that writes Like in the row under a comment, a kept class (#241). */
internal const val COMMENT_LIKE =
    "Lcom/facebook/feedback/comments/plugins/commentufi/like/InlineCommentLikePlugin;"

/** The name the socket of the buttons under each comment gives itself, in the methods that go through its plugins (#447). */
internal const val COMMENT_UFI_SOCKET = "CommentUfiSocket"

/** The plugin that writes Reply in the row under a comment, a kept class name that socket's name table loads (#447). */
internal const val COMMENT_REPLY = "com.facebook.feedback.comments.plugins.commentufi.reply.InlineCommentReplyPlugin"

/** The plugin that draws Reply as a button on public Pages' comments, in the same name table (#447). */
internal const val COMMENT_REPLY_BUTTON = "com.facebook.feedback.comments.plugins.commentufi.reply.ReplyPlugin"

/** The name the reaction picker's popup logs itself under, in the method that opens it. */
internal const val DOCK_NAME = "reactions_dock"

/** The reaction picker the Like button's long press opens, a kept class. */
internal const val UFI_DOCK = "Lcom/facebook/feedback/sharedcomponents/reactions/dock/RopeStyleUFIDockView;"

/**
 * The name the comment section gives itself in its constructor. It draws one comment and, under
 * it, either the collapsed View replies row or the open reply thread.
 */
internal const val COMMENT_SECTION = "CommentSection"

/** The state update a tap on View replies sends the comment section, named where it's sent. */
internal const val EXPAND_REPLIES = "updateState:CommentSection.expandReplySection"

/** The name the list of a post's comments, or of a thread's replies, gives itself in its constructor. */
internal const val COMMENT_LIST = "CommentListSection"

/** The name the View more replies row gives its render, a string in it. */
internal const val VIEW_MORE_REPLIES = "ViewMoreRepliesComponent.render"

/**
 * The name the View more replies row under a feed post's inline comments gives itself, in its
 * constructor, its render and one other method.
 */
internal const val FEED_VIEW_MORE_REPLIES = "FeedViewMoreRepliesComponent"

private const val VIEW = "Landroid/view/View;"

private const val OBJECTS = "[Ljava/lang/Object;"

internal const val COMMENT_SHEET_OPTIONS = "$EXTENSION_PACKAGE/comments/CommentSheetOptions;"
internal const val HOLDS_BUTTON = "$COMMENT_SHEET_OPTIONS->holdsButton(Ljava/lang/String;)Z"
internal const val HOLDS_EMOJI_ROW = "$COMMENT_SHEET_OPTIONS->holdsEmojiRow()Z"
internal const val FLATTEN_COMMENT_BOX = "$COMMENT_SHEET_OPTIONS->flattenCommentBox(Landroid/view/View;)V"
internal const val FLATTEN_SOCKET_LINE =
    "$COMMENT_SHEET_OPTIONS->flattenSocketLine(Landroid/graphics/drawable/Drawable;)Landroid/graphics/drawable/Drawable;"
internal const val HOLDS_VIEWER_BUTTONS = "$COMMENT_SHEET_OPTIONS->holdsViewerButtons()Z"
internal const val HIDES_VIDEO_COMMENT_COMPOSER = "$COMMENT_SHEET_OPTIONS->hidesVideoCommentComposer()Z"
internal const val HOLDS_BOTTOM_CONTENT = "$COMMENT_SHEET_OPTIONS->holdsBottomContent(Ljava/lang/String;)Z"
internal const val HOLDS_POST_COMMENTS = "$COMMENT_SHEET_OPTIONS->holdsPostComments(Ljava/lang/String;)Z"
internal const val HOLDS_COMMENT_DISLIKE = "$COMMENT_SHEET_OPTIONS->holdsCommentDislike()Z"
internal const val HOLDS_COMMENT_LIKE = "$COMMENT_SHEET_OPTIONS->holdsCommentLike()Z"
internal const val HOLDS_COMMENT_REPLY = "$COMMENT_SHEET_OPTIONS->holdsCommentReply(Ljava/lang/String;)Z"
internal const val SKIP_PICKER = "$COMMENT_SHEET_OPTIONS->skipReactionPicker()Z"
internal const val OPEN_REPLY_THREADS = "$COMMENT_SHEET_OPTIONS->openReplyThreads(Z)Z"
internal const val HIDES_COMMENT = "$COMMENT_SHEET_OPTIONS->hidesComment(Ljava/lang/Object;)Z"
internal const val LOAD_REST_OF_THREAD = "$COMMENT_SHEET_OPTIONS->loadRestOfThread(Ljava/lang/Object;)V"
internal const val VIEW_MORE_REPLIES_TEXT_ONLY = "$COMMENT_SHEET_OPTIONS->viewMoreRepliesTextOnly(Z)Z"
internal const val DRAWS_HIDE_REPLIES_ROW =
    "$COMMENT_SHEET_OPTIONS->drawsHideRepliesRow(ZZLjava/util/Collection;Ljava/lang/Object;)Z"
internal const val HIDE_REPLIES_WORDS = "$COMMENT_SHEET_OPTIONS->hideRepliesWords()Ljava/lang/String;"

/** The name the section drawing a comment's View replies row gives itself in its constructor. */
internal const val COLLAPSED_REPLIES = "CollapsedReplySection"

/** The number Hide replies goes by, as the sender's kind and as the state update it sends. Neither switch may use it. */
internal const val HIDE_REPLIES = 1000

/** The key on the section drawing the Hide replies row, so it never takes over the View replies row's state. */
internal const val HIDE_REPLIES_KEY = "hush_hide_replies"

/** What Facebook's icon enum calls the arrow on a View replies row. */
internal const val CHEVRON_DOWN = "CHEVRON_DOWN"
internal const val CHEVRON_UP = "CHEVRON_UP"

private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"
private const val INTEGER = "Ljava/lang/Integer;"
private const val BOOLEAN_OBJECT = "Ljava/lang/Boolean;"
private const val CHAR_SEQUENCE = "Ljava/lang/CharSequence;"
private const val FUNCTION_0 = "Lkotlin/jvm/functions/Function0;"
private const val FUNCTION_1 = "Lkotlin/jvm/functions/Function1;"

/** Facebook's comment model, a kept class the comment section casts its comment to. */
internal const val GRAPHQL_COMMENT = "Lcom/facebook/graphql/model/GraphQLComment;"

/**
 * Four switches for comments and reactions, all off until turned on.
 *
 * Hide GIF and sticker buttons: the comment box draws its buttons through a plugin socket, the one
 * that names itself [BUTTON_SOCKET] in the method going through its plugins (581 `LX/A4X;->A0I`). A
 * static (I)String name table turns a plugin's number into its class name (581 `LX/A4X;->A0J`), and
 * a static check that the socket calls with the plugin's number last decides whether the button
 * shows (581 `LX/2Ap;->A25`). Unlike the comment summaries' sockets, the check sits in another
 * class, so it's found as the one static boolean the socket calls with an int last and a switch
 * over the table's numbers. The extension goes first in it with the plugin's name, and while the
 * switch is on the GIF and sticker buttons get a no. Photo, mention and every other button stay.
 * The comment bar under a video in the full-screen viewer (fb://watch) is its own component and
 * never asks that socket. Its render (582 `LX/AET;->render`) builds the mention, sticker and GIF
 * buttons one after another, the last two through a helper handed [VIEWER_STICKER] and
 * [VIEWER_GIF], then passes all three to a builder whose child list skips a missing one (582
 * `LX/9xu;->A1H` into `LX/1bP;->A00`). Once the GIF button is built the extension is asked, and
 * while the switch is on both buttons' registers are cleared, so the bar keeps only mention.
 * 585 (`LX/09gL;->render` arm64, `LX/09gQ;->render` armv7) hands its helper (`A0B`) each button's
 * [COMPOSER_ACTION] constant as well and names only the sticker: the GIF button's label is a string
 * resource (0x7f1413dc read through `LX/02Hq;->A08`), so its constant, [VIEWER_GIF_ACTION] (`A02`
 * there), picks it out, and the children go to `LX/01U2;->A00`, which still skips a missing one.
 *
 * Plain emoji in comments and Hide stickers in comments (#624) answer the same button check for
 * the sticker and avatar buttons, and reach into the drawer the sticker and GIF buttons open:
 * [plainCommentEmoji] has the detail.
 *
 * Hide the live video comment bar (#537): a live video's player has its own bar, built by views
 * rather than Litho; LiveCommentBar.kt finds it and hands it to the extension as it's built.
 *
 * Hide the video comment box (#213): those buttons are only the box's inner row. The whole bar is
 * another component, the one class naming [VIDEO_COMMENT_BAR] that builds the row's class (583
 * `LX/98j;`, whose `A0G` builds `LX/ALy`). First thing in its render the extension is asked, and
 * while the switch is on the render returns nothing, so the box is gone with its outline. The
 * Shorts viewer a feed video opens in on 585 keeps a band for that bar under the video whatever it
 * holds, so the bar it builds is dropped, and the video keeps its full height with the seek bar
 * going down with it (#375, [dropVideoCommentBand]).
 *
 * Hide the line over the comment box (#344): the box a post page opens with is a plain view whose
 * constructor names itself [COMMENT_BOX_INIT] (585 `LX/07tV;`). It sets its own background either
 * from the theme or, behind a MobileConfig check, as a resource (`drawable/sutro_top_border`): a
 * layer list of the line's color under the box's color, the box's layer 1 dp down from the top. Right
 * after each of those calls on the box itself, the extension is handed the box, and while the switch
 * is on it moves the top layer back up and stops the ones under it drawing.
 *
 * Hide the comment box (#479) rides the same call: while its switch is on, the extension makes the
 * box gone and keeps it gone before each frame of its window, whatever background it set.
 *
 * Keep the keyboard closed when comments open (#594): the params comments open with carry
 * Facebook's pick of whether the keyboard comes up as they first load, and whether a post with no
 * comments yet skips the keyboard Facebook raises there once they've loaded. CommentKeyboard.kt
 * finds both flags and hands the extension their values as the params are built; a build where
 * they can't be found keeps the rest of the patch, with a warning saying what the switch won't do.
 *
 * Post text doesn't open comments (#594): every tap that opens a feed post's comments goes through
 * one launcher, handed params that say what was tapped. CommentTextTap.kt finds it and asks the
 * extension first thing, so a tap on the post's text opens nothing while the Comment button still
 * opens comments. A build without the launcher warns and keeps the rest.
 *
 * Hide related groups: what comes after a post's comments is drawn through another socket, the one
 * that names itself [BOTTOM_SOCKET] in the two comment surfaces' methods going through its plugins
 * (581 `LX/Aco;->A0j` and `LX/BIE;->A0j`, 580 `LX/B8E;->A1S` and `LX/BLp;->A1S`, 577 `LX/AeD;->A3Y`
 * and `LX/BLW;->A3Y`). Its name table (581 `LX/2Ap;->A0p`) names [RELATED_GROUPS], the Related
 * groups list with its Join buttons that a group post gets under its comments (#101), and its check
 * (581 `LX/2Ap;->A24`) sits in the table's class here. It's found the same way as the button check
 * and hooked the same way: while the switch is on the Related groups plugin gets a no, and the
 * socket goes on to its next plugin. Comments, the comment box and the other plugins stay.
 *
 * Hide comments under posts (#253): the few comments a feed post shows under its buttons come
 * through the socket that names itself [POST_SOCKET], the one Hide Meta AI comment summaries asks
 * about its inline summary. Its name table (584 `LX/228;->A0k`) names three variants of them,
 * [INLINE_COMMENTS], [INLINE_COMMENTS_DWELL_TIME] and [INLINE_COMMENTS_CLIENT_RANKING], and its
 * check sits in the table's class. It's found and hooked the same way as the other two sockets:
 * while the switch is on the three get a no, and the socket goes on to its next plugin, so Meta
 * AI's summary switch and the post's Comment button stay as they were. The same table names three
 * comment boxes (584 `InlineCommentComposerPlugin`, its hoisted and its anonymous variants), and
 * in 584 they draw the post's pinned comment above the box (#305), so the extension gives them the
 * same no; the list of what it holds lives there, not here.
 *
 * Hide dislike on comments (#241): the thumbs-down under a comment is built by its own plugin,
 * [COMMENT_DOWNVOTE], a kept class with one static builder that takes the comment's context and
 * props and returns the button's component, or nothing when Facebook has none to show (584
 * `A00(LX/6u7;LX/4Fk;)LX/97H;`). The extension goes first in it, and while the switch is on the
 * builder returns nothing, so the socket of a comment's buttons (584 `LX/4Fu;->A03`) still counts
 * the plugin as present and draws Like, Reply, the reaction icons and their count as it does next
 * to a thumbs-down. 0.19.0 answered no for the plugin in that socket's check instead (584
 * `LX/228;->A2C`), and the reaction icons and count went with the thumbs-down.
 *
 * Hide Like on comments (#241): Like in that row is written by one of two plugins. The kept
 * [COMMENT_LIKE] has one static builder that takes the comment's context and answers the Like
 * text, or nothing when the comment has none to like (585 arm64 `A00(LX/07T7;)Landroid/text/Spannable;`).
 * The other, `commentufi.like.LikePlugin`, draws Like as a button beside the thumbs-down on public
 * Pages' comments, and its builder is folded into the plugin table's own (585 `LX/01xX;->A00`).
 * Both write Like through one method, the SpannableString one the kept builder calls with the
 * comment (585 `LX/05Mi;->A03`), and that's what's held, so the row keeps Reply, the reaction icons
 * and their count either way. Holding the kept builder alone left the button beside the thumbs-down.
 *
 * Hide Reply on comments (#447): Reply has no builder of its own to hold, as its kept plugin only
 * hands the table a shared one. So it goes through the socket of the buttons under each comment,
 * which names itself [COMMENT_UFI_SOCKET] (586 `LX/06Tc;->render`). Its name table (586
 * `LX/01xJ;->A0t`) names [COMMENT_REPLY] and [COMMENT_REPLY_BUTTON], the Pages-style button, and it's
 * found and hooked the same way as the comment box's button socket: while the switch is on the two
 * get a no and the socket goes on to its next plugin. View replies is a section of its own under the
 * comment, so it stays.
 *
 * Hide badges like Top fan on comments (#485): the badge by a commenter's name is a plugin of the
 * two sockets that draw that name, [TITLE_SOCKET] and [META_TITLE_SOCKET], and each socket asks a
 * static check of its own class by number before it draws one. [commenterBadgeCheck] has how the
 * check and the badge's number are read; the hook goes first in each check and answers no for that
 * number while the switch is on. Every other number goes on to Facebook's code untouched.
 *
 * Like only: a long press on Like opens the reaction picker through one method that builds
 * [UFI_DOCK] in a popup and logs [DOCK_NAME] (581 `LX/3FO;->A06`, each an instance (View, View)V
 * method). The extension goes first there, and while the switch is on the method returns before
 * anything opens, so a tap on Like still likes.
 *
 * Open every reply thread: the comment section, which names itself [COMMENT_SECTION] in its
 * constructor (581 `LX/AeN`), keeps whether its reply thread is open in a boolean of its state
 * class (581 `LX/AeO;->A06`). Its initial-state method writes it false (581 `A0n`), a tap on View
 * replies sends the [EXPAND_REPLIES] update that sets it true, and the method drawing the comment's
 * children reads it: open draws the ExpandedReplySection, which loads the thread through its own
 * paginated replies list, and closed draws the CollapsedReplySection with the View replies row. The
 * flag is found through the update: the number the update is built with picks the arm of the
 * state's update switch, and that arm's first boolean write is the flag. Just before the
 * initial-state method returns, the extension is handed the flag and its answer is written back, so
 * with the switch on every comment starts the way a tap on View replies leaves it.
 *
 * Load whole reply threads (#140, #536): an open thread's replies sit in a [COMMENT_LIST] that
 * draws the View more replies pager under them, the one with the down arrow (588 `LX/0Eay`), while
 * there's another page. The pager keeps the page's loader in a field, a lambda that names its
 * captures (588 `LX/0VmA`: `$paginableList`, `$depth`), and a tap on the pager runs it. The list
 * also has a flag for paging on by itself as its end comes into view (588 `LX/0Do0;->A0W`), which
 * the thread writes false. Up to 0.24.0 the switch turned that flag true, but on 588 a reply list
 * with it true drops the pager and never loads its next page, so a thread stopped after its first
 * page with nothing to tap (#536). Now the flag stays Facebook's and the extension is handed the
 * pager first thing in its render, which Facebook runs as the pager is laid out near the screen.
 * While the switch is on it runs the pager's loader once per page, the way a tap would, so the rest
 * of a thread follows as it's scrolled, a page at a time and only as far as the reader goes.
 * Replies the server sends along with their comment are drawn as an open thread with no pager, only
 * the View more replies row, and sponsored posts have a comment section of their own. Both are in
 * [adsReplyThreads]'s file (#740).
 *
 * Show hidden comments (#678) adds no bytecode: the View hidden comments row, and View more hidden
 * comments after it, are the same pager with its loader's `$isFoldedPager` capture true (588
 * `LX/0VmA`), and a tap on that row runs the same loader. The extension runs a folded pager's loader
 * once per page at any depth while the switch is on, so Facebook sends only what the tap would.
 *
 * Tap anywhere on View more replies (#219): the row's render names [VIEW_MORE_REPLIES] (584
 * `LX/BbN;->render`). It reads one server-set boolean (584 `LX/4EB;->A09` into v16) and builds its
 * tap target with one static call on either side of a check of it (584 `LX/2C8;->A01`). True, the
 * call wraps only the row's icon and words, which then sit in a plain row, so a tap past the words
 * does nothing. False, the plain row is built first and the call wraps all of it, and the tap
 * target puts its click straight on that row's own node (584 `LX/2C9;->A1e`). Both sides hand the
 * same load-more handler (584 `LX/CiR`) the tap. The same boolean also picks a few paddings and the row's height. Right after Facebook
 * reads it, the extension is handed it, and while the switch is on the answer is false, so the
 * row is built the way Facebook builds it for everyone the flag is off for.
 * The row under a feed post's inline comments names [FEED_VIEW_MORE_REPLIES] (584 `LX/5yr;->A0l`)
 * and reads the same boolean (into v21). True, it wraps the icon and words in the tap target and
 * finishes the outer row bare; false, it finishes the row and wraps all of it. The call on either
 * side of that check is the row's finishing call (584 `LX/4B4;->A0K`), the words' side again first,
 * so the same search finds it and the same hook goes in.
 * The View more replies pager under an open reply thread, the one with the down arrow, is another
 * component again (584 `LX/DXS;->render`), drawn by the thread's [COMMENT_LIST] and naming nothing.
 * It reads the same boolean (into v21): true, it wraps the arrow and words in its tap target and sets
 * that in a plain row; false, the tap target is the whole padded row. It's found as the one thing
 * the list makes whose render asks that answer, and the same hook goes in after it (#219, where the
 * switch reached View 7 replies but not this row).
 *
 * Hide comments with shop links and Hide comments with your words (#118): the same comment section
 * draws its one comment, with its replies, in the one method of it besides the constructor that
 * names [COMMENT_SECTION] (582 `LX/5mz;->A2F`). Its comment sits in a props holder kept in one field
 * of the section (582 `A05:LX/2Z5;`), whose Object field the method reads and casts to
 * [GRAPHQL_COMMENT]. First thing there, the extension is handed that comment, and a yes returns
 * no children, as Facebook's own comment list section does when it has nothing to draw.
 *
 * Hide replies button (#325): Facebook has no way back once a thread is open, because the
 * [EXPAND_REPLIES] update only ever sets the flag. So the comment draws a second collapsed section
 * above an open thread's replies, the one that names itself [COLLAPSED_REPLIES] (585 `LX/09xV`),
 * built with the sender Facebook's own builds but with [HIDE_REPLIES] as its kind. That number
 * follows the same arm of the sender (585 `LX/0D6e;->invoke`), which sends it as the update number,
 * and the state answers it by writing the flag false. The section gives its row a count of -1, and
 * the row's render (585 `LX/09xd;->render`) turns that into the words Hide replies and an up arrow.
 * No part of Facebook's own code runs differently while the switch is off, except for the checks of
 * that number. A thread open for any reason but a tap, its own server config or a reply just
 * written for instance, stays open whatever the flag says, so it gets no button. A build these
 * places don't fit keeps the rest of the patch, with the switch doing nothing and a warning saying
 * why. Everything's read from the code: the 32-bit build matches arm64 instruction for instruction
 * with its classes renamed.
 *
 * Show only comments that match: while the comment search box holds words, Hide comments' hook
 * above leaves out the comments without them, and the comment list is built again each time the
 * words change, through a state update of the patch's own and the list's and comment section's
 * equality methods ([commentFilter] has the detail). A build where they don't fit keeps the rest of
 * the patch, with that switch doing nothing and a warning saying why.
 *
 * What a held comment offers (#607): the glimpse a held comment opens takes each option, and its
 * row of reactions, through hooks of their own, and a comment left with nothing doesn't open the
 * older comment sheet instead ([holdHeldCommentParts] has the detail). Where an account gets that
 * older sheet in place of the glimpse, its plugin rows, its own rows and its reaction row go through
 * hooks of their own too ([holdHeldCommentSheet]).
 *
 * Hide who is typing in comments (#170), Hide the new comments pop-up (#185) and Show every reaction
 * on comments (#241) are nameless patches this one carries, [incomingCommentTypingPatch],
 * [newCommentsPillPatch] and [commentReactionRowPatch]. Block in a post's menu (#714) is another,
 * [postBlockPatch], and so is Hold a profile picture to see it bigger on reaction lists (#796),
 * [reactorPicturePatch].
 *
 * In the default selection with every switch off, so nothing changes until one is turned on.
 */
@Suppress("unused")
val commentSheetOptionsPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Comment sheet options",
    description = "Small fixes for comments. Stop a long press on Like from opening reactions, or only a hold whose " +
        "finger stopped the scrolling feed, hide the GIF and " +
        "sticker buttons, have the sticker button open plain emoji, keep stickers out of the comment box, show every reply without tapping View replies, open a public post's comment on Facebook's website when View replies comes up empty, load a whole reply thread as you " +
        "scroll, load the comments Facebook hides behind View hidden comments, close an open reply thread with a Hide replies button, open more replies with a tap anywhere on their row, hide the comments under feed posts, hide the thumbs-down on comments or turn it into a Block button, put Block on reaction lists and in a post's menu, hide Like on comments, hide Reply on comments, make comments read only with Like, Reply and the comment box gone in one switch, hide badges like Top fan on comments, hide Related groups under group posts, hide comments with shop links or your words, show only the comments a search matches, hide who is typing and the new comments pop-up, keep every reaction beside a comment's count, hide the emoji row over the comment box, keep the keyboard closed when comments open, stop a tap on a post's text from opening its comments, hide the reactions, Reply, Copy, Report, Hide comment, Share and View edit history a held comment offers, hide the line over the comment box, hide the comment box under full-screen videos, and hide the comment box and reactions along the bottom of live videos. Starts off. Turn on the parts you want in " +
        "Hushfacebook settings > Comments and writing.",
) {
    category("Comments")
    dependsOn(settingsPatch, facebookExtensionPatch, incomingCommentTypingPatch, newCommentsPillPatch, commentBlockPatch, reactorBlockPatch, reactorPicturePatch, postBlockPatch, commentReactionRowPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        // Everything is found before anything changes, so a build missing one part is left as it was.
        requireStatusMethod("commentSheetOptions")
        val buttons = buttonSocket(
            holders(GIF_BUTTON),
            holders(BUTTON_SOCKET).flatMap { methodsHolding(it, BUTTON_SOCKET) },
        ) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }
        val bottom = bottomSocket(
            holders(RELATED_GROUPS),
            holders(BOTTOM_SOCKET).flatMap { methodsHolding(it, BOTTOM_SOCKET) },
        ) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }
        if (bottom.check.descriptor() == buttons.check.descriptor()) {
            refuse("the comment box and the bottom of the comments lead to one check, ${bottom.check.descriptor()}")
        }
        val post = postSocket(
            holders(INLINE_COMMENTS),
            holders(POST_SOCKET).flatMap { methodsHolding(it, POST_SOCKET) },
        ) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }
        if (post.check.descriptor() == buttons.check.descriptor() || post.check.descriptor() == bottom.check.descriptor()) {
            refuse("the socket under a post's buttons leads to another socket's check, ${post.check.descriptor()}")
        }
        val ufi = commentUfiSocket(
            holders(COMMENT_REPLY),
            holders(COMMENT_UFI_SOCKET).flatMap { methodsHolding(it, COMMENT_UFI_SOCKET) },
        ) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }
        if (ufi.check.descriptor() in listOf(buttons, bottom, post).map { it.check.descriptor() }) {
            refuse("the socket of a comment's buttons leads to another socket's check, ${ufi.check.descriptor()}")
        }
        val dislike = dislikeBuild(classDefByOrNull(COMMENT_DOWNVOTE)) { dislikeSwitches() }
        val like = likeText(likeBuilder(classDefByOrNull(COMMENT_LIKE)))
        if ((classDefByOrNull(like.definingClass)?.methods?.singleOrNull { it.descriptor() == like.descriptor() }
                ?.localRegisterCount() ?: 0) < 1
        ) refuse("${like.descriptor()} has no local register for the hook")
        val dock = reactionPicker(holders(DOCK_NAME))
        val threads = replyThreads(
            holders(COMMENT_SECTION),
            holders(EXPAND_REPLIES).flatMap { methodsHolding(it, EXPAND_REPLIES) },
        ) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }
        val drawn = commentDraw(holders(COMMENT_SECTION))
        val replyRow = replyRowTap(holders(VIEW_MORE_REPLIES))
        val feedReplyRow = replyRowTap(holders(FEED_VIEW_MORE_REPLIES), FEED_VIEW_MORE_REPLIES)
        val threadPager = threadPagerTap(holders(COMMENT_LIST), replyRow) { types ->
            types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type }
        }
        val filter = commentFilter(holders(COMMENT_LIST), drawn) { types ->
            types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type }
        }
        // 585's bar no longer names its GIF button, so the bar is found by its sticker and the enum constant.
        val gifAction = classDefByOrNull(COMPOSER_ACTION)?.let { enumConstant(it, VIEWER_GIF_ACTION) }
        // 587 names the sticker button through a static label method, so its render is found among the label's callers.
        val stickerHolders = holders(VIEWER_STICKER)
        val viewer = viewerButtons(stickerHolders, gifAction, stickerLabelCallers(stickerHolders))
        // 585 builds the video bar inside the player chrome's own method, so with no render of its own the inline form is used.
        val barHolders = holders(VIDEO_COMMENT_BAR)
        val videoBar = if (videoCommentBarRenders(barHolders, viewer.render).isEmpty()) null else videoCommentBar(barHolders, viewer.render)
        val inlineBar = if (videoBar == null) inlineCommentBar(barHolders, viewer.render) else null
        val band = videoCommentBand()
        // The band's hooks go in at indices read from untouched code, so none of its methods may take another hook here.
        // The hooks found after dropVideoCommentBand below read their spots from the code as the band left it.
        val hooked = listOfNotNull(
            buttons.check, bottom.check, post.check, ufi.check, dislike.method, like, dock, threads.initialState, drawn.render,
            replyRow.render, feedReplyRow.render, threadPager.render, viewer.render, videoBar, inlineBar?.render,
            filter?.build, filter?.apply, filter?.listEqual, filter?.equal,
        ).map { it.descriptor() }.toSet()
        (listOf(band.builder, band.root, band.list) + band.chained.map { it.render }).firstOrNull { it.descriptor() in hooked }?.let {
            refuse("${it.descriptor()} holds the video comment band and another hook")
        }

        mutableClassDefBy(buttons.check.definingClass).methods.single { it.descriptor() == buttons.check.descriptor() }
            .holdButtons(buttons.table)
        mutableClassDefBy(bottom.check.definingClass).methods.single { it.descriptor() == bottom.check.descriptor() }
            .holdButtons(bottom.table, HOLDS_BOTTOM_CONTENT)
        mutableClassDefBy(post.check.definingClass).methods.single { it.descriptor() == post.check.descriptor() }
            .holdButtons(post.table, HOLDS_POST_COMMENTS)
        mutableClassDefBy(ufi.check.definingClass).methods.single { it.descriptor() == ufi.check.descriptor() }
            .holdButtons(ufi.table, HOLDS_COMMENT_REPLY)
        mutableClassDefBy(dislike.method.definingClass).methods.single { it.descriptor() == dislike.method.descriptor() }
            .holdDislike(dislike)
        mutableClassDefBy(like.definingClass).methods.single { it.descriptor() == like.descriptor() }
            .holdBuild(HOLDS_COMMENT_LIKE)
        mutableClassDefBy(dock.definingClass).methods.single { it.descriptor() == dock.descriptor() }
            .skipPicker()
        mutableClassDefBy(threads.initialState.definingClass).methods
            .single { it.descriptor() == threads.initialState.descriptor() }
            .openReplyThreads(threads)
        // #740: a sponsored post's comments are drawn by a section of their own; a build without it warns and keeps the rest.
        val adsThreads = adsReplyThreads(holders(ADS_COMMENT_SECTION)) { types ->
            types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type }
        }
        adsThreads?.let { ads ->
            mutableClassDefBy(ads.initialState.definingClass).methods
                .single { it.descriptor() == ads.initialState.descriptor() }
                .openReplyThreads(ads)
        }
        mutableClassDefBy(drawn.render.definingClass).methods.single { it.descriptor() == drawn.render.descriptor() }
            .hideComments(drawn)
        mutableClassDefBy(replyRow.render.definingClass).methods.single { it.descriptor() == replyRow.render.descriptor() }
            .tapWholeReplyRow(replyRow)
        mutableClassDefBy(feedReplyRow.render.definingClass).methods
            .single { it.descriptor() == feedReplyRow.render.descriptor() }
            .tapWholeReplyRow(feedReplyRow)
        mutableClassDefBy(threadPager.render.definingClass).methods
            .single { it.descriptor() == threadPager.render.descriptor() }
            .apply {
                tapWholeReplyRow(threadPager)
                loadRestOfThread()
            }
        mutableClassDefBy(viewer.render.definingClass).methods.single { it.descriptor() == viewer.render.descriptor() }
            .holdViewerButtons(viewer)
        videoBar?.let { bar ->
            mutableClassDefBy(bar.definingClass).methods.single { it.descriptor() == bar.descriptor() }.hideVideoCommentComposer()
        }
        inlineBar?.let { bar ->
            mutableClassDefBy(bar.render.definingClass).methods.single { it.descriptor() == bar.render.descriptor() }
                .hideInlineCommentBar(bar)
        }
        // #375: the band the Shorts viewer keeps for that bar under the video, the room for it in the video's height, and the seek bar over it.
        dropVideoCommentBand(band)
        emojiRowCheck(holders(EMOJI_ROW))?.let { check ->
            mutableClassDefBy(check.definingClass).methods.single { it.descriptor() == check.descriptor() }.holdEmojiRow()
        }
        // #485: each socket that draws by a commenter's name asks its own check, and the badge's number is held first there.
        for ((socket, plugin) in COMMENTER_BADGES) {
            val found = commenterBadgeCheck(holders(socket), socket, plugin) ?: continue
            if (found.check.descriptor() in hooked) {
                patchLog.warning("$PATCH: ${found.check.descriptor()} holds $plugin and another hook. Hide badges like Top fan on comments leaves that badge in this build")
                continue
            }
            mutableClassDefBy(found.check.definingClass).methods.single { it.descriptor() == found.check.descriptor() }
                .holdCommenterBadge(found.number)
        }
        commentBoxBackground(holders(COMMENT_BOX_INIT))?.let { box ->
            mutableClassDefBy(box.init.definingClass).methods.single { it.descriptor() == box.init.descriptor() }
                .flattenCommentBox(box)
        }
        socketBackground(holders(EMOJI_ROW))?.let { socket ->
            mutableClassDefBy(socket.render.definingClass).methods.single { it.descriptor() == socket.render.descriptor() }
                .flattenSocketLine(socket)
        }
        // Last, and read from the methods as they stand: the hooks above add to the draw and the row.
        fun mutable(method: Method) = mutableClassDefBy(method.definingClass).methods.single { it.descriptor() == method.descriptor() }
        hideRepliesParts(
            holders(EXPAND_REPLIES).flatMap { methodsHolding(it, EXPAND_REPLIES) }.distinctBy { it.descriptor() }.single(),
            threads.flag,
            mutable(drawn.render),
            holders(COLLAPSED_REPLIES),
            mutable(replyRow.render),
        ) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }?.forEach { part ->
            mutable(part.method).insertAll(part.insertions)
        }
        filter?.let { filterComments(it) }
        // #740: the same row under replies sent along with their comment; a build without it warns and keeps the rest.
        previewListener(holders(LOAD_MORE_REPLIES))?.let { mutable(replyRow.render).loadRestOfPreview(it) }
        // D#336: what became of a tap on View replies; a build it doesn't fit warns and keeps the rest.
        watchMissingReplies(listOfNotNull(threads.initialState, adsThreads?.initialState), ::holders)
        // #537: the live video's bar, on its own; a build without it warns and keeps the rest.
        hideLiveCommentBar(PATCH)
        // #594: the params comments open with, on their own; a build without them warns and keeps the rest.
        keepCommentKeyboardClosed(PATCH)
        // #594: the launcher comments open through; a build without it warns and keeps the rest.
        keepCommentsClosedOnTextTap(PATCH)
        // #624: the comment box's drawer, three hooks on their own; a build without one warns and keeps the rest.
        plainCommentEmoji(PATCH)
        // #607: what a held comment offers, three hooks on their own; a build without one warns and keeps the rest.
        holdHeldCommentParts(PATCH)
        // #607: the older comment sheet some accounts get in its place, three hooks of its own the same way.
        holdHeldCommentSheet(PATCH)
        enableStatus("commentSheetOptions")
    }
}

/**
 * The pre-input socket's check of whether a plugin applies, from [holders], the classes loading
 * [EMOJI_ROW]: the one static (object, int) boolean method of the class whose render names
 * [PRE_INPUT_SOCKET] and [EMOJI_ROW] and calls it. The socket numbers its two plugins, 1 for Meta
 * AI's pills and 0 for the emoji row, and the check opens on that number: not zero runs on to Meta
 * AI's own check, zero jumps to the emoji row's (584: LX/9eB;->A03). A build where the socket moved
 * keeps the rest of the patch, with Hide the emoji row on comments left doing nothing and a warning
 * saying why.
 */
internal fun emojiRowCheck(holders: List<ClassDef>): Method? {
    fun skip(why: String): Method? {
        patchLog.warning("$PATCH: $why. Hide the emoji row on comments does nothing in this build")
        return null
    }
    val renders = holders.flatMap { methodsHolding(it, EMOJI_ROW) }.filter { holdsString(it, PRE_INPUT_SOCKET) }
    val render = renders.singleOrNull() ?: return skip("expected one render naming $PRE_INPUT_SOCKET and the emoji row, found ${renders.size}")
    val owner = holders.single { it.type == render.definingClass }
    val checks = calls(render).filter { call ->
        call.definingClass == owner.type && call.returnType == "Z" &&
            call.parameterTypes.size == 2 && call.parameterTypes.last().toString() == "I"
    }.map { it.descriptor() }.distinct().mapNotNull { called -> owner.methods.singleOrNull { it.descriptor() == called } }
        .filter { AccessFlags.STATIC.isSet(it.accessFlags) }
    val check = checks.singleOrNull() ?: return skip("expected one applies check in ${render.descriptor()}, found ${checks.size}")
    if (check.localRegisterCount() < 1) return skip("${check.descriptor()} has no local register for the hook")
    val code = check.implementation!!.instructions.toList()
    val opening = code.firstOrNull()
    if (opening?.opcode != Opcode.IF_EQZ || (opening as OneRegisterInstruction).registerA != check.parameterRegisterNumber(1)) {
        return skip("${check.descriptor()} doesn't open on the plugin's number")
    }
    // The opening branch sits at code unit 0, so its offset is where plugin 0's check starts.
    val zero = (opening as OffsetInstruction).codeOffset
    var unit = 0
    val pills = code.takeWhile { instruction -> (unit < zero).also { unit += instruction.codeUnits } }.any {
        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.definingClass == META_AI_PILLS
    }
    if (!pills) return skip("${check.descriptor()}'s non-zero path doesn't ask $META_AI_PILLS")
    return check
}

/** First thing in the pre-input socket's applies check: for plugin 0, the emoji row, answer no while the extension says so. */
internal fun MutableMethod.holdEmojiRow() {
    addInstructions(
        0,
        """
            if-nez p1, :check
            invoke-static {}, $HOLDS_EMOJI_ROW
            move-result v0
            if-eqz v0, :check
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("check", getInstruction(0)),
    )
}

/** The comment box's constructor, the register holding the box, and each call there that sets the box's background. */
internal class CommentBoxBackground(val init: Method, val box: Int, val calls: List<Int>)

/** The receiver of an invoke, in either form. */
private fun receiver(instruction: Instruction): Int? = when (instruction) {
    is FiveRegisterInstruction -> instruction.registerC.takeIf { instruction.registerCount > 0 }
    is RegisterRangeInstruction -> instruction.startRegister.takeIf { instruction.registerCount > 0 }
    else -> null
}

/**
 * The comment box's constructor, from [holders], the classes loading [COMMENT_BOX_INIT]: the one
 * constructor naming it, and in it each [BACKGROUND_SETTERS] call made on the box itself, that is
 * on a register holding what the superclass constructor was called on (585 `LX/07tV;-><init>`:
 * setBackground with the theme's drawable, and setBackgroundResource of `sutro_top_border` when
 * the theme has none or a MobileConfig check is off). Where the constructor makes neither call
 * itself, they're the ones in the one private helper it calls on the box that makes them on its
 * own this, and `init` is that helper (588's Android 9 build). A build where that moved keeps the rest of
 * the patch, with Hide the line over the comment box left doing nothing and a warning saying why.
 */
internal fun commentBoxBackground(holders: List<ClassDef>): CommentBoxBackground? {
    fun skip(why: String): CommentBoxBackground? {
        patchLog.warning("$PATCH: $why. Hide the line over the comment box does nothing in this build")
        return null
    }
    val inits = holders.flatMap { methodsHolding(it, COMMENT_BOX_INIT) }.filter { it.name == "<init>" }
    val init = inits.singleOrNull() ?: return skip("expected one constructor naming $COMMENT_BOX_INIT, found ${inits.size}")
    val owner = holders.single { it.type == init.definingClass }
    val code = init.implementation!!.instructions.toList()
    fun called(index: Int) = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
    val superCall = code.indices.firstOrNull { index ->
        code[index].opcode.let { it == Opcode.INVOKE_DIRECT || it == Opcode.INVOKE_DIRECT_RANGE } &&
            called(index)?.let { it.name == "<init>" && it.definingClass == owner.superclass } == true
    } ?: return skip("${init.descriptor()} doesn't call ${owner.superclass}'s constructor")
    val box = receiver(code[superCall]) ?: return skip("${init.descriptor()}'s superclass call has no receiver")
    val boxWriters = init.writersReaching(superCall, box)
    val calls = (superCall + 1 until code.size).filter { index ->
        code[index].opcode.let { it == Opcode.INVOKE_VIRTUAL || it == Opcode.INVOKE_VIRTUAL_RANGE } &&
            called(index)?.let { it.definingClass == VIEW && it.name in BACKGROUND_SETTERS } == true &&
            receiver(code[index]) == box && init.writersReaching(index, box) == boxWriters
    }
    if (calls.isNotEmpty()) return CommentBoxBackground(init, box, calls)
    // 588's Android 9 build moves both calls into a private helper the constructor calls on the box
    // last (`LX/08jc;->A01(Landroid/util/AttributeSet;)V`), which sets them on its own this.
    val helpers = (superCall + 1 until code.size).mapNotNull { index ->
        val call = called(index)?.takeIf {
            code[index].opcode.let { it == Opcode.INVOKE_DIRECT || it == Opcode.INVOKE_DIRECT_RANGE } &&
                it.definingClass == owner.type && it.name != "<init>" &&
                receiver(code[index]) == box && init.writersReaching(index, box) == boxWriters
        } ?: return@mapNotNull null
        owner.methods.singleOrNull { method ->
            method.name == call.name && method.returnType == call.returnType &&
                method.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString) &&
                AccessFlags.PRIVATE.isSet(method.accessFlags) && !AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.implementation != null
        }
    }.distinct().mapNotNull { helper -> commentBoxHelperBackground(helper) }
    return helpers.singleOrNull() ?: skip(
        "${init.descriptor()} sets no background on the box, and ${helpers.size} of its private helpers called on the box do",
    )
}

/** [helper]'s [BACKGROUND_SETTERS] calls on its own this, still the one it was called on, or null when it makes none. */
private fun commentBoxHelperBackground(helper: Method): CommentBoxBackground? {
    val self = helper.localRegisterCount()
    val body = helper.implementation!!.instructions.toList()
    val calls = body.indices.filter { index ->
        body[index].opcode.let { it == Opcode.INVOKE_VIRTUAL || it == Opcode.INVOKE_VIRTUAL_RANGE } &&
            ((body[index] as? ReferenceInstruction)?.reference as? MethodReference)
                ?.let { it.definingClass == VIEW && it.name in BACKGROUND_SETTERS } == true &&
            receiver(body[index]) == self && helper.writersReaching(index, self) == listOf(-1)
    }
    return if (calls.isEmpty()) null else CommentBoxBackground(helper, self, calls)
}

/**
 * Right after each of the box's background calls, the extension is handed the box. Each goes in
 * before the instruction that followed the call, which keeps its labels, so only the call itself
 * runs into it; the last goes in first so the earlier indexes hold.
 */
internal fun MutableMethod.flattenCommentBox(found: CommentBoxBackground) {
    found.calls.sortedDescending().forEach { call ->
        addInstructions(call + 1, "invoke-static/range { v${found.box} .. v${found.box} }, $FLATTEN_COMMENT_BOX")
    }
}

/** The pre-input socket's render, and the index of the move-result taking the drawable it loads, in the register it names. */
internal class SocketBackground(val render: Method, val moveResult: Int, val register: Int)

/**
 * The pre-input socket's render, from [holders], the classes loading [EMOJI_ROW]: the one render
 * naming [PRE_INPUT_SOCKET] and the emoji row, and in it the one `Context.getDrawable(int)` call,
 * whose drawable the socket draws behind itself (585 `LX/0B0k;->render`: `sutro_top_border`, the
 * comment box's own layers). A build where that moved keeps the rest of the patch, with the line
 * over the emoji row left showing and a warning saying why.
 */
internal fun socketBackground(holders: List<ClassDef>): SocketBackground? {
    fun skip(why: String): SocketBackground? {
        patchLog.warning("$PATCH: $why. Hide the line over the comment box leaves the line over the emoji row in this build")
        return null
    }
    val renders = holders.flatMap { methodsHolding(it, EMOJI_ROW) }.filter { holdsString(it, PRE_INPUT_SOCKET) }
    val render = renders.singleOrNull() ?: return skip("expected one render naming $PRE_INPUT_SOCKET and the emoji row, found ${renders.size}")
    val code = render.implementation!!.instructions.toList()
    val loads = code.indices.filter { index ->
        val call = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        code[index].opcode == Opcode.INVOKE_VIRTUAL && call != null && call.definingClass == "Landroid/content/Context;" &&
            call.name == "getDrawable" && call.parameterTypes.map(CharSequence::toString) == listOf("I")
    }
    val load = loads.singleOrNull() ?: return skip("expected one getDrawable call in ${render.descriptor()}, found ${loads.size}")
    val result = code.getOrNull(load + 1)
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT) return skip("${render.descriptor()} doesn't keep its drawable")
    return SocketBackground(render, load + 1, (result as OneRegisterInstruction).registerA)
}

/** Right after the socket's drawable is taken, the extension hands it back flattened or as it was. */
internal fun MutableMethod.flattenSocketLine(found: SocketBackground) {
    val drawable = found.register
    addInstructions(
        found.moveResult + 1,
        """
            invoke-static/range { v$drawable .. v$drawable }, $FLATTEN_SOCKET_LINE
            move-result-object v$drawable
        """,
    )
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun holders(string: String) =
    classDefByStrings(string, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }

private fun calls(method: Method): List<MethodReference> =
    method.implementation?.instructions?.toList().orEmpty().mapNotNull { instruction ->
        if (!instruction.opcode.name.startsWith("invoke")) return@mapNotNull null
        (instruction as ReferenceInstruction).reference as? MethodReference
    }

/**
 * The comment box's button socket, from [holders], the classes loading [GIF_BUTTON], and
 * [sockets], the methods loading [BUTTON_SOCKET]. [classes] reads the classes of the types it's
 * given, so the check can be looked at in whichever class holds it. The table is the one name table
 * naming both buttons; see [pluginCheck] for the check.
 */
internal fun buttonSocket(
    holders: List<ClassDef>,
    sockets: List<Method>,
    classes: (Set<String>) -> Map<String, ClassDef>,
): PluginSocket = pluginCheck(holders, sockets, classes, BUTTON_SOCKET, GIF_BUTTON, STICKER_BUTTON)

/**
 * The socket under a post's comments, from [holders], the classes loading [RELATED_GROUPS], and
 * [sockets], the methods loading [BOTTOM_SOCKET]. The table is the one name table naming the
 * Related groups plugin; see [pluginCheck] for the check, which may share the table's class.
 */
internal fun bottomSocket(
    holders: List<ClassDef>,
    sockets: List<Method>,
    classes: (Set<String>) -> Map<String, ClassDef>,
): PluginSocket = pluginCheck(holders, sockets, classes, BOTTOM_SOCKET, RELATED_GROUPS)

/**
 * The socket under a post's buttons, from [holders], the classes loading [INLINE_COMMENTS], and
 * [sockets], the methods loading [POST_SOCKET]. The table is the one name table naming the inline
 * comments and their client-ranked variant; see [pluginCheck] for the check.
 */
internal fun postSocket(
    holders: List<ClassDef>,
    sockets: List<Method>,
    classes: (Set<String>) -> Map<String, ClassDef>,
): PluginSocket = pluginCheck(holders, sockets, classes, POST_SOCKET, INLINE_COMMENTS, INLINE_COMMENTS_CLIENT_RANKING)

/**
 * The socket of the buttons under each comment, from [holders], the classes loading [COMMENT_REPLY],
 * and [sockets], the methods loading [COMMENT_UFI_SOCKET]. The table is the one name table naming
 * both Reply plugins; the check is found as in [pluginCheck] (#447).
 */
internal fun commentUfiSocket(
    holders: List<ClassDef>,
    sockets: List<Method>,
    classes: (Set<String>) -> Map<String, ClassDef>,
): PluginSocket = pluginCheck(holders, sockets, classes, COMMENT_UFI_SOCKET, COMMENT_REPLY, COMMENT_REPLY_BUTTON)

/**
 * Where the thumbs-down under a comment is built: [method] makes the button's [component], and the
 * hook asks the extension at [at], with [free] a register it may write there. At 0 it's the whole
 * builder, as 588's; otherwise one case of a switch, and [free] is the register that case loads a
 * constant into first.
 */
internal class DislikeBuild(val method: Method, val at: Int, val free: Int, val component: String)

/**
 * The thumbs-down's build: the one static method of [plugin], the class [COMMENT_DOWNVOTE], that
 * takes two objects, the comment's context and props, and returns an object, the button's
 * component, with a local register for the hook. 589 keeps the class with no such method: Redex
 * inlined it as one case of a static switch over the comment UFI plugins (LX/01tS;->A0Y, beside the
 * Hide and Unhide plugins' builders), so then the build is the one case of [inlined], the static
 * methods naming FeedbackLoggingParams, that makes the button ([inlinedDislike]). Refuses without the
 * class, with more than one such method or without one build either way.
 */
internal fun dislikeBuild(plugin: ClassDef?, inlined: () -> List<Method>): DislikeBuild {
    if (plugin == null) refuse("no class $COMMENT_DOWNVOTE")
    val builders = plugin.methods.filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.returnType.startsWith("L") &&
            method.parameterTypes.size == 2 &&
            method.parameterTypes.all { it.startsWith("L") }
    }
    if (builders.size > 1) refuse(
        "expected one static builder of two objects in $COMMENT_DOWNVOTE, found ${builders.size}: " +
            builders.joinToString { it.descriptor() },
    )
    builders.singleOrNull()?.let { builder ->
        if (builder.localRegisterCount() < 1) refuse("${builder.descriptor()} has no local register for the hook")
        return DislikeBuild(builder, 0, 0, builder.returnType)
    }
    val cases = inlined().distinctBy { it.descriptor() }.mapNotNull(::inlinedDislike)
    return cases.singleOrNull() ?: refuse(
        "expected one static builder of two objects in $COMMENT_DOWNVOTE or one switch case making its button, " +
            "found ${cases.size}: " + cases.joinToString { "${it.method.descriptor()}@${it.at}" },
    )
}

/**
 * The thumbs-down component's constructor's parameters: the logging params, the session, the
 * comment's tree, the comment, its feedback, the commenter's name and a flag. Null takes any object.
 */
private val DISLIKE_COMPONENT_PARAMS = listOf(
    "Lcom/facebook/api/ufiservices/common/FeedbackLoggingParams;", "Lcom/facebook/auth/usersession/FbUserSession;", null,
    GRAPHQL_COMMENT, "Lcom/facebook/graphql/model/GraphQLFeedback;", "Ljava/lang/String;", "Z",
)

/** Whether [call] is a constructor taking [DISLIKE_COMPONENT_PARAMS]. */
internal fun isDislikeConstructor(call: MethodReference): Boolean {
    val types = call.parameterTypes.map { it.toString() }
    return call.name == "<init>" && types.size == DISLIKE_COMPONENT_PARAMS.size &&
        types.zip(DISLIKE_COMPONENT_PARAMS).all { (type, wanted) -> if (wanted == null) type.startsWith("L") else type == wanted }
}

/** Whether [method] is static, answers an object and calls a constructor taking [DISLIKE_COMPONENT_PARAMS]. */
internal fun callsDislikeConstructor(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType.startsWith("L") &&
        method.implementation?.instructions?.any { instruction ->
            (instruction.opcode == Opcode.INVOKE_DIRECT || instruction.opcode == Opcode.INVOKE_DIRECT_RANGE) &&
                ((instruction as ReferenceInstruction).reference as? MethodReference)?.let(::isDislikeConstructor) == true
        } == true

/**
 * The case of static [method]'s one switch that makes the thumbs-down component: the one new-instance
 * constructed with [isDislikeConstructor], in the case starting last before it. Its first instruction
 * must load a constant into a register under 16, which the hook may then use. Null otherwise.
 */
internal fun inlinedDislike(method: Method): DislikeBuild? {
    if (!callsDislikeConstructor(method)) return null
    val code = method.implementation!!.instructions.toList()
    val makes = code.indices.filter { index ->
        if (code[index].opcode != Opcode.NEW_INSTANCE) return@filter false
        val init = (index + 1 until code.size).firstOrNull {
            code[it].opcode == Opcode.INVOKE_DIRECT || code[it].opcode == Opcode.INVOKE_DIRECT_RANGE
        } ?: return@filter false
        val call = (code[init] as ReferenceInstruction).reference as? MethodReference ?: return@filter false
        isDislikeConstructor(call) && call.definingClass == ((code[index] as ReferenceInstruction).reference as TypeReference).type
    }
    val make = makes.singleOrNull() ?: return null
    val byAddress = addressed(method)
    val indexAt = byAddress.keys.withIndex().associate { (index, address) -> address to index }
    val (switchAddress, switch) = byAddress.entries.singleOrNull {
        it.value.opcode == Opcode.PACKED_SWITCH || it.value.opcode == Opcode.SPARSE_SWITCH
    } ?: return null
    val payload = byAddress[switchAddress + (switch as OffsetInstruction).codeOffset] as? SwitchPayload ?: return null
    val at = payload.switchElements.mapNotNull { indexAt[switchAddress + it.offset] }.filter { it <= make }.maxOrNull() ?: return null
    val first = code[at]
    if (first !is NarrowLiteralInstruction || first.opcode !in setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)) return null
    val free = (first as OneRegisterInstruction).registerA
    if (free > 15) return null
    return DislikeBuild(method, at, free, ((code[make] as ReferenceInstruction).reference as TypeReference).type)
}

/**
 * The builder of Like in the row under a comment: the one static method of [plugin], the class
 * [COMMENT_LIKE], that takes the comment's context and answers the Like text as a Spannable, or
 * nothing when the comment has none, with a local register for the hook. Refuses without the class
 * or with any other number of such methods.
 */
internal fun likeBuilder(plugin: ClassDef?): Method {
    if (plugin == null) refuse("no class $COMMENT_LIKE")
    val builders = plugin.methods.filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.returnType == "Landroid/text/Spannable;" &&
            method.parameterTypes.size == 1
    }
    val builder = builders.singleOrNull() ?: refuse(
        "expected one static Spannable builder of one object in $COMMENT_LIKE, found ${builders.size}: " +
            builders.joinToString { it.descriptor() },
    )
    if (builder.localRegisterCount() < 1) refuse("${builder.descriptor()} has no local register for the hook")
    return builder
}

/**
 * What writes Like, for both Like plugins: the one method [builder], the kept plugin's, calls that
 * takes a GraphQLComment and answers a SpannableString. 585's Android 9 build reads the comment's
 * feedback id in [builder] and hands the writer (`LX/05QE;->A00`) that instead, so with no such call
 * it's the one SpannableString call taking [builder]'s own argument, the comment's context. Refuses
 * with any other number of them.
 */
internal fun likeText(builder: Method): MethodReference {
    val spannables = calls(builder).filter { it.returnType == "Landroid/text/SpannableString;" }
    val context = builder.parameterTypes.single().toString()
    val writers = spannables.filter { GRAPHQL_COMMENT in it.parameterTypes }
        .ifEmpty { spannables.filter { call -> call.parameterTypes.any { it.toString() == context } } }
        .distinctBy { it.descriptor() }
    return writers.singleOrNull() ?: refuse(
        "expected ${builder.descriptor()} to write Like through one method, found ${writers.size}: " +
            writers.joinToString { it.descriptor() },
    )
}

/**
 * A socket named [socket] whose name table names [plugin], and [alsoNamed] when it's given. The
 * table is the one static (I)String name table among [holders] loading [plugin]. The check is the
 * one static boolean method a method of [sockets] calls along with the table, with an int last, a
 * switch over the same numbers as the table's and a local register for the hook. [classes] reads
 * the classes the calls name. Refuses unless there's exactly one of each.
 */
internal fun pluginCheck(
    holders: List<ClassDef>,
    sockets: List<Method>,
    classes: (Set<String>) -> Map<String, ClassDef>,
    socket: String,
    plugin: String,
    alsoNamed: String? = null,
): PluginSocket {
    val tables = holders.flatMap { methodsHolding(it, plugin) }.filter(::isNameTable).distinctBy { it.descriptor() }
    val table = tables.singleOrNull() ?: refuse("expected one name table naming $plugin, found ${tables.size}")
    if (alsoNamed != null && !holdsString(table, alsoNamed)) refuse("${table.descriptor()} names $plugin but not $alsoNamed")
    val numbers = switchKeys(table).singleOrNull() ?: refuse("${table.descriptor()} has more than one switch")

    val tableCall = table.descriptor()
    val callers = sockets.filter { method -> calls(method).any { it.descriptor() == tableCall } }
    if (callers.isEmpty()) refuse("no method naming $socket calls $tableCall")
    val called = callers.flatMap(::calls).filter { call ->
        call.returnType == "Z" && call.parameterTypes.lastOrNull()?.toString() == "I"
    }.associateBy { it.descriptor() }
    val owners = classes(called.values.map { it.definingClass }.toSet())
    val checks = called.keys.mapNotNull { descriptor ->
        owners[called.getValue(descriptor).definingClass]?.methods?.singleOrNull { it.descriptor() == descriptor }
    }.filter { method -> AccessFlags.STATIC.isSet(method.accessFlags) && numbers in switchKeys(method) }
    val check = checks.singleOrNull() ?: refuse(
        "expected one check of $tableCall's plugins, found ${checks.size}: ${checks.joinToString { it.descriptor() }}",
    )
    if (check.localRegisterCount() < 1) refuse("${check.descriptor()} has no local register for the hook")
    return PluginSocket(table, check)
}

/** Whether [method] opens the reaction picker: an instance (View, View)V method building [UFI_DOCK] and logging [DOCK_NAME]. */
internal fun isReactionPicker(method: Method): Boolean {
    if (AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "V") return false
    if (method.parameterTypes.map(CharSequence::toString) != listOf(VIEW, VIEW)) return false
    if (!holdsString(method, DOCK_NAME)) return false
    return method.implementation?.instructions?.any { instruction ->
        instruction.opcode == Opcode.NEW_INSTANCE &&
            ((instruction as ReferenceInstruction).reference as? TypeReference)?.type == UFI_DOCK
    } == true
}

/** The one method among [holders], the classes loading [DOCK_NAME], that opens the reaction picker. */
internal fun reactionPicker(holders: List<ClassDef>): Method {
    val pickers = holders.flatMap { methodsHolding(it, DOCK_NAME) }.filter(::isReactionPicker).distinctBy { it.descriptor() }
    val picker = pickers.singleOrNull() ?: refuse(
        "expected one method opening $UFI_DOCK that logs \"$DOCK_NAME\", found ${pickers.size}",
    )
    if (picker.localRegisterCount() < 1) refuse("${picker.descriptor()} has no local register for the hook")
    return picker
}

/**
 * First thing in a socket's check: get the plugin's name from [table] with the check's own number,
 * ask the extension ([hook], a static (String)Z), and answer no when it holds that plugin. Otherwise
 * the check runs from its first instruction. The number is the last register, so the calls take it
 * as a range.
 */
internal fun MutableMethod.holdButtons(table: Method, hook: String = HOLDS_BUTTON) {
    val number = implementation!!.registerCount - 1
    addInstructions(
        0,
        """
            invoke-static/range { v$number .. v$number }, ${table.descriptor()}
            move-result-object v0
            invoke-static { v0 }, $hook
            move-result v0
            if-eqz v0, :check
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("check", getInstruction(0)),
    )
}

/**
 * First thing where a button under a comment is built, the thumbs-down or Like: while the
 * extension's [call] says so, return nothing.
 */
internal fun MutableMethod.holdBuild(call: String) {
    addInstructions(
        0,
        """
            invoke-static {}, $call
            move-result v0
            if-eqz v0, :build
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("build", getInstruction(0)),
    )
}

/**
 * [holdBuild] with [HOLDS_COMMENT_DISLIKE] for a whole builder; for a switch case, the same question
 * at the case's start on [DislikeBuild.free], taking the case's label so the switch lands on it, with
 * a no going on through a trailing nop to the case as it was.
 */
internal fun MutableMethod.holdDislike(build: DislikeBuild) {
    if (build.at == 0) return holdBuild(HOLDS_COMMENT_DISLIKE)
    val free = build.free
    addInstructionsAtControlFlowLabel(
        build.at,
        """
            invoke-static {}, $HOLDS_COMMENT_DISLIKE
            move-result v$free
            if-eqz v$free, :build
            const/4 v$free, 0x0
            return-object v$free
            :build
            nop
        """,
    )
}

/** The static methods of the classes naming FeedbackLoggingParams, where 589 builds the thumbs-down in a switch. */
internal fun dislikeSwitches(): List<Method> = buildList {
    classDefForEachReferencing(types = listOf(DISLIKE_COMPONENT_PARAMS[0]!!)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(this) { AccessFlags.STATIC.isSet(it.accessFlags) && inlinedDislike(it) != null }
    }
}

/** First thing where the reaction picker opens: while the extension says so, return before it does. */
internal fun MutableMethod.skipPicker() {
    addInstructions(
        0,
        """
            invoke-static {}, $SKIP_PICKER
            move-result v0
            if-eqz v0, :open
            return-void
        """,
        ExternalLabel("open", getInstruction(0)),
    )
}

/**
 * The comment section's [initialState] method and the open flag of its state, [flag], which the
 * method writes false at instruction [write] before its one return-void at [end].
 */
internal class ReplyThreads(val initialState: Method, val flag: FieldReference, val write: Int, val end: Int)

private fun Instruction.methodCall() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun FieldReference.sameAs(other: FieldReference) =
    definingClass == other.definingClass && name == other.name && type == other.type

private fun Instruction.writes(register: Int): Boolean {
    if (!opcode.setsRegister() || this !is OneRegisterInstruction) return false
    return registerA == register || (opcode.setsWideRegister() && registerA + 1 == register)
}

/** The literal the nearest instruction before [index] that writes [register] puts there, or null. */
private fun literalBefore(code: List<Instruction>, index: Int, register: Int): Int? =
    (index - 1 downTo 0).map { code[it] }.firstOrNull { it.writes(register) }
        .let { (it as? NarrowLiteralInstruction)?.narrowLiteral }

private val UPDATE_FACTORIES = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
private val UPDATE_CONSTRUCTORS = setOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE)
private val INT_MOVES = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)
private val REFERENCE_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)
private val CALL_RESULTS = setOf(Opcode.MOVE_RESULT, Opcode.MOVE_RESULT_WIDE, Opcode.MOVE_RESULT_OBJECT)

/** The instructions a run of code can't fall through: where an arm of a merged sender ends. */
private val RUN_ENDS = setOf(
    Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32, Opcode.THROW,
    Opcode.RETURN_VOID, Opcode.RETURN, Opcode.RETURN_WIDE, Opcode.RETURN_OBJECT,
)

/** Whether [instruction] builds something from an Object[] and an int: a static factory or a constructor. */
private fun buildsFromObjectsAndNumber(instruction: Instruction): Boolean {
    val call = instruction.methodCall() ?: return false
    return call.parameterTypes.map(CharSequence::toString) == listOf(OBJECTS, "I") && when (instruction.opcode) {
        in UPDATE_FACTORIES -> call.returnType.startsWith("L")
        in UPDATE_CONSTRUCTORS -> call.name == "<init>"
        else -> false
    }
}

/** Whether [instruction] calls a static factory that takes an Object[] alone, adding the number itself (589). */
private fun buildsFromObjects(instruction: Instruction): Boolean {
    val call = instruction.methodCall() ?: return false
    return instruction.opcode in UPDATE_FACTORIES && call.returnType.startsWith("L") &&
        call.parameterTypes.map(CharSequence::toString) == listOf(OBJECTS)
}

/**
 * The index of the last call before [EXPAND_REPLIES] in [update], in the run of code that reaches
 * it, that builds something from an Object[] and an int, or from an Object[] alone. 589's sender
 * (arm64 `LX/0IIf;->invoke`) is a merged lambda whose arm for expanding the comments, just before,
 * builds from an Object[] and an int, so the look stops where that arm ends.
 */
private fun expandBuild(update: Method): Int {
    val code = update.implementation?.instructions?.toList().orEmpty()
    val named = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == EXPAND_REPLIES }
    if (named < 0) refuse("${update.descriptor()} doesn't name \"$EXPAND_REPLIES\"")
    val run = (named - 1 downTo 0).takeWhile { code[it].opcode !in RUN_ENDS }
    return run.firstOrNull { buildsFromObjectsAndNumber(code[it]) || buildsFromObjects(code[it]) }
        ?: refuse("${update.descriptor()} builds no update from an Object[] before \"$EXPAND_REPLIES\"")
}

/**
 * The update a sender sends: its [type], its [number], the index [at] of the call building it, and
 * [inlined], the call inside the factory [at] calls that builds it from the Object[] and the number,
 * when the factory takes the Object[] alone. Null when the number is handed over at [at].
 */
internal data class ExpandUpdate(val type: String, val number: Int, val at: Int, val inlined: MethodReference?)

/**
 * The update [update] sends, read from the last call before [EXPAND_REPLIES] that builds something
 * from an Object[] and an int, a static factory on 577 and 581 and a constructor on 580. The number
 * is the int, and it has to be a literal. 589 calls a static factory taking the Object[] alone
 * (arm64 `LX/0Amd;->A0Z`), which sets the number itself and builds the update with a constructor
 * taking both; [classes] reads that factory.
 */
internal fun expandUpdate(update: Method, classes: (Set<String>) -> Map<String, ClassDef>): ExpandUpdate {
    val code = update.implementation?.instructions?.toList().orEmpty()
    val build = expandBuild(update)
    val call = code[build].methodCall()!!
    if (buildsFromObjectsAndNumber(code[build])) {
        val type = if (code[build].opcode in UPDATE_FACTORIES) call.returnType else call.definingClass
        val number = literalBefore(code, build, code[build].namedRegisters().last())
            ?: refuse("${update.descriptor()} builds its update with a number that isn't a literal")
        return ExpandUpdate(type, number, build, null)
    }
    val where = "${call.definingClass}->${call.name}"
    val factory = classes(setOf(call.definingClass))[call.definingClass]?.methods?.firstOrNull {
        it.name == call.name && it.returnType == call.returnType &&
            it.parameterTypes.map(CharSequence::toString) == listOf(OBJECTS)
    } ?: refuse("${update.descriptor()} builds its update with $where, which isn't in this APK")
    val body = factory.implementation?.instructions?.toList().orEmpty()
    val makes = body.indices.filter { buildsFromObjectsAndNumber(body[it]) }
    val make = makes.singleOrNull() ?: refuse("expected $where to build one thing from an Object[] and a number, found ${makes.size}")
    val registers = body[make].namedRegisters()
    if (registers[registers.size - 2] != factory.implementation!!.registerCount - 1) {
        refuse("$where doesn't build its update from the Object[] it takes")
    }
    val number = literalBefore(body, make, registers.last()) ?: refuse("$where builds its update with a number that isn't a literal")
    val made = body[make].methodCall()!!
    val type = if (body[make].opcode in UPDATE_FACTORIES) made.returnType else made.definingClass
    return ExpandUpdate(type, number, build, made)
}

/** The one update method of [state], an instance ([type])V method. Refuses on any other number of them. */
private fun stateUpdate(state: ClassDef, type: String): Method {
    val methods = state.methods.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" &&
            it.parameterTypes.map(CharSequence::toString) == listOf(type)
    }
    return methods.singleOrNull() ?: refuse("expected one update method on ${state.type}, found ${methods.size}")
}

/** The index of [method]'s first switch, and for each of its keys the index its arm starts at, -1 if that's between instructions. */
private fun switchArms(method: Method): Pair<Int, Map<Int, Int>> {
    val code = method.implementation?.instructions?.toList().orEmpty()
    val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
    val switch = code.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }
    if (switch < 0) refuse("${method.descriptor()} has no switch")
    val payload = code.getOrNull(addresses.indexOf(addresses[switch] + (code[switch] as OffsetInstruction).codeOffset))
        as? SwitchPayload ?: refuse("${method.descriptor()}'s switch has no payload")
    return switch to payload.switchElements.associate { it.key to addresses.indexOf(addresses[switch] + it.offset) }
}

/**
 * The boolean on [state] that the arm for update [number] of its one update method, an instance
 * ([type])V method with a switch, writes first. Refuses unless there's exactly one such method,
 * an arm for the number, and a boolean write on [state] in that arm before it leaves.
 */
internal fun openFlag(state: ClassDef, type: String, number: Int): FieldReference {
    val apply = stateUpdate(state, type)
    val code = apply.implementation?.instructions?.toList().orEmpty()
    val start = switchArms(apply).second[number] ?: refuse("${apply.descriptor()} has no arm for update $number")
    if (start < 0) refuse("${apply.descriptor()}'s arm for update $number lands between instructions")
    return code.drop(start)
        .takeWhile { !it.opcode.name.startsWith("return") && it.opcode != Opcode.THROW }
        .firstOrNull { it.opcode == Opcode.IPUT_BOOLEAN && it.field()?.definingClass == state.type }
        ?.field() ?: refuse("${apply.descriptor()}'s arm for update $number writes no boolean on ${state.type}")
}

/**
 * The comment section's reply flag and the method that starts it, from [sections], the classes
 * loading [COMMENT_SECTION], and [updates], the methods loading [EXPAND_REPLIES]. [classes] reads
 * the state class.
 *
 * The section is the one class whose constructor names itself [COMMENT_SECTION]. Its state is the
 * one class its no-argument methods make, and the flag is the boolean [EXPAND_REPLIES]'s update
 * sets on it ([openFlag]). The initial-state method is the section's one instance (x)V method that
 * writes the flag without reading it. It must write it once, from a literal false, then run
 * straight to its one return-void with nothing jumping in and the state's register kept, so the
 * hook just before that return still has the state and a free register to work with.
 */
internal fun replyThreads(
    sections: List<ClassDef>,
    updates: List<Method>,
    classes: (Set<String>) -> Map<String, ClassDef>,
): ReplyThreads {
    val section = sectionNamed(sections, COMMENT_SECTION)
    val sent = updates.distinctBy { it.descriptor() }
    val update = sent.singleOrNull() ?: refuse("expected one method sending \"$EXPAND_REPLIES\", found ${sent.size}")
    val (type, number) = expandUpdate(update, classes)
    return threadStart(section, openFlag(sectionState(section, classes), type, number))
}

/** The one class of [sections] whose constructor names itself [name]. */
internal fun sectionNamed(sections: List<ClassDef>, name: String): ClassDef {
    val named = sections.filter { section ->
        section.methods.any { it.name == "<init>" && holdsString(it, name) }
    }.distinctBy { it.type }
    return named.singleOrNull() ?: refuse("expected one class naming itself \"$name\", found ${named.size}")
}

/** The state of [section]: the one class its no-argument methods make. [classes] reads it. */
internal fun sectionState(section: ClassDef, classes: (Set<String>) -> Map<String, ClassDef>): ClassDef {
    val made = section.methods.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.isEmpty() && it.returnType.startsWith("L")
    }.flatMap { method ->
        method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.NEW_INSTANCE }
            .map { ((it as ReferenceInstruction).reference as TypeReference).type }
    }.toSet()
    val stateType = made.singleOrNull() ?: refuse("expected one state class made by ${section.type}, found ${made.size}")
    return classes(setOf(stateType))[stateType] ?: refuse("$stateType isn't in this APK")
}

/**
 * The initial-state method of [section], its one instance (x)V method that writes [flag], a boolean
 * of its state, without reading it. It must write it once, from a literal false, then run straight
 * to its one return-void with nothing jumping in and the state's register kept.
 */
internal fun threadStart(section: ClassDef, flag: FieldReference): ReplyThreads {
    fun touching(method: Method, opcode: Opcode) = method.implementation?.instructions?.toList().orEmpty()
        .withIndex().filter { (_, instruction) -> instruction.opcode == opcode && instruction.field()?.sameAs(flag) == true }
        .map { it.index }
    val starters = section.methods.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.parameterTypes.size == 1 &&
            touching(it, Opcode.IPUT_BOOLEAN).isNotEmpty() && touching(it, Opcode.IGET_BOOLEAN).isEmpty()
    }
    val start = starters.singleOrNull()
        ?: refuse("expected one method of ${section.type} starting its reply flag, found ${starters.size}")
    val where = start.descriptor()
    val write = touching(start, Opcode.IPUT_BOOLEAN).singleOrNull() ?: refuse("$where writes the reply flag more than once")
    val code = start.implementation!!.instructions.toList()
    val put = code[write] as TwoRegisterInstruction
    if (literalBefore(code, write, put.registerA) != 0) refuse("$where doesn't start the reply flag false")
    val end = code.indices.singleOrNull { code[it].opcode == Opcode.RETURN_VOID }
        ?: refuse("$where doesn't have exactly one return-void")
    if (end < write || code.indices.any { code[it].opcode.name.startsWith("return") && it != end }) {
        refuse("$where doesn't end at one return-void after the reply flag")
    }
    val flow = ControlFlow.of(start)
    for (index in code.indices) {
        for (next in flow.normal[index] + flow.exceptional[index]) {
            if (next in write + 1..end && next != index + 1) refuse("$where has a jump to instruction $next, after the reply flag")
        }
    }
    if ((write + 1 until end).any { flow.normal[it] != listOf(it + 1) || code[it].writes(put.registerB) }) {
        refuse("$where doesn't run straight from the reply flag to its return with the state kept")
    }
    if (freeRegister(put.registerB) >= start.localRegisterCount()) refuse("$where has no local register for the hook")
    return ReplyThreads(start, flag, write, end)
}

/**
 * The comment section's draw method, [render]; the field of the section holding its props,
 * [props]; and the props' Object field the comment is read from, [comment].
 */
internal class CommentDraw(val render: Method, val props: FieldReference, val comment: FieldReference)

/**
 * Where the comment section draws its comment, from [sections], the classes loading
 * [COMMENT_SECTION]. The section is the one class whose constructor names itself. Its draw method
 * is its one other instance method naming [COMMENT_SECTION], with one argument and an object
 * returned. The comment is read from the one Object field whose read the method casts straight to
 * [GRAPHQL_COMMENT], on a props type the section keeps exactly one instance field of. Refuses
 * unless each is exactly one and the method has a local register for the hook.
 */
internal fun commentDraw(sections: List<ClassDef>): CommentDraw {
    val named = sections.filter { section ->
        section.methods.any { it.name == "<init>" && holdsString(it, COMMENT_SECTION) }
    }.distinctBy { it.type }
    val section = named.singleOrNull()
        ?: refuse("expected one class naming itself \"$COMMENT_SECTION\", found ${named.size}")
    val renders = section.methods.filter {
        it.name != "<init>" && !AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.size == 1 &&
            it.returnType.startsWith("L") && holdsString(it, COMMENT_SECTION)
    }
    val render = renders.singleOrNull()
        ?: refuse("expected one method of ${section.type} drawing its comment, found ${renders.size}")
    val where = render.descriptor()
    val code = render.implementation?.instructions?.toList().orEmpty()
    val reads = code.indices.filter { index ->
        val read = code[index]
        val cast = code.getOrNull(index + 1) ?: return@filter false
        read.opcode == Opcode.IGET_OBJECT && read.field()?.type == "Ljava/lang/Object;" &&
            cast.opcode == Opcode.CHECK_CAST &&
            ((cast as ReferenceInstruction).reference as? TypeReference)?.type == GRAPHQL_COMMENT &&
            (cast as OneRegisterInstruction).registerA == (read as TwoRegisterInstruction).registerA
    }.mapNotNull { code[it].field() }.distinctBy { "${it.definingClass}->${it.name}" }
    val comment = reads.singleOrNull() ?: refuse("$where reads its comment from ${reads.size} fields, not one")
    val holders = section.fields.filter { it.type == comment.definingClass && !AccessFlags.STATIC.isSet(it.accessFlags) }
    val props = holders.singleOrNull()
        ?: refuse("expected one field of ${section.type} holding ${comment.definingClass}, found ${holders.size}")
    if (render.localRegisterCount() < 1) refuse("$where has no local register for the hook")
    return CommentDraw(render, props, comment)
}

/**
 * First thing where the comment section draws: its comment out of the props, the extension asked
 * with it, and no children returned on a yes. Props not set yet go on to Facebook's code, which
 * meets them as it would. The section is copied into v0 first: 582's render has 46 registers,
 * and an iget can only name v0 to v15.
 */
internal fun MutableMethod.hideComments(drawn: CommentDraw) {
    val props = drawn.props.let { "${it.definingClass}->${it.name}:${it.type}" }
    val comment = drawn.comment.let { "${it.definingClass}->${it.name}:${it.type}" }
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            iget-object v0, v0, $props
            if-eqz v0, :draw
            iget-object v0, v0, $comment
            invoke-static { v0 }, $HIDES_COMMENT
            move-result v0
            if-eqz v0, :draw
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("draw", getInstruction(0)),
    )
}

/** The register the reply hook borrows: any but the state's, every register being free at the return. */
internal fun freeRegister(state: Int) = if (state == 0) 1 else 0

/**
 * Just before the initial-state method returns, hand the extension the reply flag as Facebook
 * left it and write back its answer. The state's register is the one the flag was written
 * through, and the call takes the flag as a range.
 */
internal fun MutableMethod.openReplyThreads(threads: ReplyThreads) {
    val state = getInstruction<TwoRegisterInstruction>(threads.write).registerB
    val field = threads.flag.let { "${it.definingClass}->${it.name}:${it.type}" }
    val free = freeRegister(state)
    addInstructions(
        threads.end,
        """
            iget-boolean v$free, v$state, $field
            invoke-static/range { v$free .. v$free }, $OPEN_REPLY_THREADS
            move-result v$free
            iput-boolean v$free, v$state, $field
        """,
    )
}

/**
 * First thing in the View more replies pager's render, hand the extension the pager, which keeps
 * the loader its tap runs. The render is the pager's own instance method, so the pager is `p0`,
 * and the call takes it as a range, which reaches past v15. Refuses a static render.
 */
internal fun MutableMethod.loadRestOfThread() {
    if (AccessFlags.STATIC.isSet(accessFlags)) refuse("${descriptor()} is static, with no pager to hand on")
    addInstructions(0, "invoke-static/range { p0 .. p0 }, $LOAD_REST_OF_THREAD")
}

/**
 * Where the View more replies row picks which part of itself takes a tap: its [render], the
 * `move-result` that keeps Facebook's answer, [kept], and the answer's register, [flag].
 */
internal class ReplyRowTap(val render: Method, val kept: Int, val flag: Int)

/**
 * The render behind [named], a method of [owner] naming its row. 588 moves the feed row's tap
 * wrapper, and the name with it, into a static of the row's class (arm64 `LX/06Yv;->A0A`) that the
 * render calls, so a static with one caller in its class stands for that caller.
 */
private fun rowRender(owner: ClassDef, named: Method): Method {
    if (!AccessFlags.STATIC.isSet(named.accessFlags)) return named
    val parameters = named.parameterTypes.map { it.toString() }
    return owner.methods.filter { caller ->
        calls(caller).any { call ->
            call.definingClass == owner.type && call.name == named.name && call.returnType == named.returnType &&
                call.parameterTypes.map { it.toString() } == parameters
        }
    }.singleOrNull() ?: named
}

/**
 * A View more replies row, from [holders], the classes loading [name] ([VIEW_MORE_REPLIES] or
 * [FEED_VIEW_MORE_REPLIES]). Its render is the one method naming it that answers an object, the
 * constructor and the feed row's other method answering nothing, or the method calling that one
 * when it's a static of the row's class ([rowRender]). It finishes the row with one
 * static call made in two places, one on each side of checks of the same boolean: an `if-eqz`
 * that falls through to the call (the boolean true, where only the words take a tap) and an
 * `if-eqz` that jumps to it (the boolean false, where the whole row is wrapped as the tap
 * target), the fall-through's call coming first in the method. That boolean reaches both checks
 * from one write only, the `move-result` of a call answering it, and the hook goes right after
 * that write, so the write must run straight into the next instruction and nothing may jump
 * there. Refuses unless each holds.
 */
internal fun replyRowTap(holders: List<ClassDef>, name: String = VIEW_MORE_REPLIES): ReplyRowTap {
    val renders = holders.flatMap { owner ->
        methodsHolding(owner, name).filter { it.returnType.startsWith("L") }.map { rowRender(owner, it) }
    }.distinctBy { it.descriptor() }
    val render = renders.singleOrNull()
        ?: refuse("expected one method naming \"$name\" that answers an object, found ${renders.size}")
    val where = render.descriptor()
    val code = render.implementation!!.instructions.toList()
    val flow = ControlFlow.of(render)

    /** The static call at [index] that answers an object, or null. */
    fun builderAt(index: Int) = code.getOrNull(index)?.takeIf { it.opcode == Opcode.INVOKE_STATIC }?.methodCall()
        ?.takeIf { it.returnType.startsWith("L") }?.toString()

    val falls = mutableSetOf<Pair<Int, String>>()
    val jumps = mutableSetOf<Pair<Int, String>>()
    val checksOf = mutableMapOf<Int, MutableList<Int>>()
    for ((index, instruction) in code.withIndex()) {
        if (instruction.opcode != Opcode.IF_EQZ) continue
        val register = (instruction as OneRegisterInstruction).registerA
        checksOf.getOrPut(register) { mutableListOf() } += index
        builderAt(index + 1)?.let { falls += register to it }
        builderAt(flow.normal[index].first())?.let { jumps += register to it }
    }
    val sides = falls.intersect(jumps)
    val (flag, checks) = if (sides.isEmpty()) inlinedTapSides(render, code, flow) else {
        val (flag, builder) = sides.singleOrNull()
            ?: refuse("$where builds a tap target on both sides of ${sides.size} checks, not one")
        val made = code.count { it.opcode == Opcode.INVOKE_STATIC && it.methodCall()?.toString() == builder }
        if (made != 2) refuse("$where builds its tap target $made times, not twice")
        // The words are wrapped before the row holding them is built, so the call a check falls into
        // comes first and the one a check jumps to wraps the finished row. A build that swapped the two
        // would turn the switch into words-only taps for everyone.
        val wordsAt = checksOf.getValue(flag).map { it + 1 }.filter { builderAt(it) == builder }.distinct()
        val rowAt = checksOf.getValue(flag).map { flow.normal[it].first() }.filter { builderAt(it) == builder }.distinct()
        if (wordsAt.size != 1 || rowAt.size != 1 || wordsAt[0] >= rowAt[0]) {
            refuse("$where doesn't wrap the words before the whole row")
        }
        flag to checksOf.getValue(flag).filter { builderAt(it + 1) == builder || builderAt(flow.normal[it].first()) == builder }
    }
    val writers = checks.flatMap { render.writersReaching(it, flag) }.distinct()
    val kept = writers.singleOrNull() ?: refuse("$where sets v$flag ${writers.size} ways before its checks, not one")
    if (kept < 1 || code[kept].opcode != Opcode.MOVE_RESULT || code[kept - 1].methodCall()?.returnType != "Z") {
        refuse("$where doesn't take v$flag from a call answering a boolean")
    }
    if (flag > 255) refuse("$where keeps its flag in v$flag, out of a move-result's reach")
    val at = kept + 1
    if (flow.normal[kept] != listOf(at)) refuse("$where doesn't run straight on from v$flag's write")
    for (index in code.indices) {
        for (next in flow.normal[index] + flow.exceptional[index]) {
            if (next == at && index != kept) refuse("$where has a jump to instruction $at, where the hook goes")
        }
    }
    return ReplyRowTap(render, kept, flag)
}

/**
 * [replyRowTap]'s boolean and the checks that pick a side when no one static wraps both sides. 589
 * wraps the sheet row's words with a static (`LX/0Amd;->A0T`) and builds the whole row's wrapper in
 * line (`LX/02NE;->A00` and a child set on it), and its feed row tests the boolean with `if-nez` on
 * the row's side. So each check's sides are read as straight runs, up to a branch or an instruction
 * something jumps to: the boolean true side (an `if-eqz`'s fall-through, an `if-nez`'s target) and
 * the false side. A true run and a false run of checks of one register, sharing no instruction, wrap
 * a tap target alike when both call one static answering an object or both store into one object
 * field (the wrapper's click). One register must have such pairs, with one true run (the words)
 * before one false run (the whole row). Refuses otherwise.
 */
private fun inlinedTapSides(render: Method, code: List<Instruction>, flow: ControlFlow): Pair<Int, List<Int>> {
    val where = render.descriptor()
    val entered = code.indices.flatMap { from -> flow.normal[from].filter { it != from + 1 } }.toSet()

    /** What the straight run from [start] wraps with: its static object calls and the object fields it stores. */
    fun run(start: Int): Pair<IntRange, Set<String>> {
        var end = start
        while (end < code.size && (end == start || end !in entered) && flow.normal[end] == listOf(end + 1)) end++
        val keys = (start until end).mapNotNull { index ->
            val instruction = code[index]
            when {
                instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE ->
                    instruction.methodCall()?.takeIf { it.returnType.startsWith("L") }?.toString()
                instruction.opcode == Opcode.IPUT_OBJECT -> (instruction as ReferenceInstruction).reference.toString()
                else -> null
            }
        }.toSet()
        return (start until end) to keys
    }

    class Side(val check: Int, val start: Int, val span: IntRange, val keys: Set<String>)
    val trues = mutableMapOf<Int, MutableList<Side>>()
    val falses = mutableMapOf<Int, MutableList<Side>>()
    for ((index, instruction) in code.withIndex()) {
        if (instruction.opcode != Opcode.IF_EQZ && instruction.opcode != Opcode.IF_NEZ) continue
        val register = (instruction as OneRegisterInstruction).registerA
        // A branch's successors are its target, then its fall-through.
        val successors = flow.normal[index]
        if (successors.size < 2) continue
        val (whenTrue, whenFalse) =
            if (instruction.opcode == Opcode.IF_EQZ) successors[1] to successors[0] else successors[0] to successors[1]
        run(whenTrue).let { (span, keys) -> trues.getOrPut(register) { mutableListOf() } += Side(index, whenTrue, span, keys) }
        run(whenFalse).let { (span, keys) -> falses.getOrPut(register) { mutableListOf() } += Side(index, whenFalse, span, keys) }
    }
    val pairs = trues.flatMap { (register, words) ->
        words.flatMap { word ->
            falses[register].orEmpty().filter { row ->
                row.span.none { it in word.span } && row.keys.any { it in word.keys }
            }.map { row -> Triple(register, word, row) }
        }
    }
    val flags = pairs.map { it.first }.distinct()
    val flag = flags.singleOrNull() ?: refuse("$where builds a tap target on both sides of ${flags.size} checks, not one")
    val wordsAt = pairs.map { it.second.start }.distinct()
    val rowAt = pairs.map { it.third.start }.distinct()
    if (wordsAt.size != 1 || rowAt.size != 1 || wordsAt[0] >= rowAt[0]) refuse("$where doesn't wrap the words before the whole row")
    return flag to pairs.flatMap { listOf(it.second.check, it.third.check) }.distinct()
}

/**
 * The View more replies pager at the end of an open reply thread, from [lists], the classes loading
 * [COMMENT_LIST], [sheetRow], the comment sheet's View more replies row, and [classes], which reads
 * the classes it's handed. The pager names nothing, so it's found through the list that draws it:
 * the one class whose constructor names [COMMENT_LIST], the classes its methods make, and of those
 * the one with a one-argument method answering an object that asks the same server answer
 * [sheetRow] keeps. That ask runs straight into its `move-result`, the hook goes right after it, so
 * nothing may jump there, and at least two checks of the answer must be reached by that write alone.
 * Refuses unless each holds.
 */
internal fun threadPagerTap(
    lists: List<ClassDef>,
    sheetRow: ReplyRowTap,
    classes: (Set<String>) -> Map<String, ClassDef>,
): ReplyRowTap {
    val named = lists.filter { holder -> holder.methods.any { it.name == "<init>" && holdsString(it, COMMENT_LIST) } }
        .distinctBy { it.type }
    val list = named.singleOrNull() ?: refuse("expected one class naming itself \"$COMMENT_LIST\", found ${named.size}")
    val ask = sheetRow.render.implementation!!.instructions.toList()[sheetRow.kept - 1].methodCall()?.toString()
        ?: refuse("${sheetRow.render.descriptor()} keeps an answer no call gave it")

    val made = list.methods.flatMap { method ->
        method.implementation?.instructions?.mapNotNull { instruction ->
            if (instruction.opcode != Opcode.NEW_INSTANCE) return@mapNotNull null
            ((instruction as ReferenceInstruction).reference as TypeReference).type
        }.orEmpty()
    }.toSet() - list.type - sheetRow.render.definingClass
    val renders = classes(made).values.flatMap { it.methods }.filter { method ->
        method.parameterTypes.size == 1 && method.returnType.startsWith("L") &&
            method.implementation?.instructions?.any { it.methodCall()?.toString() == ask } == true
    }.distinctBy { it.descriptor() }
    val render = renders.singleOrNull()
        ?: refuse("expected one renderer ${list.type} makes that asks $ask, found ${renders.size}")
    val where = render.descriptor()
    val code = render.implementation!!.instructions.toList()
    val asks = code.indices.filter { code[it].methodCall()?.toString() == ask }
    val asked = asks.singleOrNull() ?: refuse("$where asks $ask ${asks.size} times, not once")
    val kept = asked + 1
    if (code.getOrNull(kept)?.opcode != Opcode.MOVE_RESULT) refuse("$where doesn't keep the answer of $ask")
    val flag = (code[kept] as OneRegisterInstruction).registerA
    if (flag > 255) refuse("$where keeps its flag in v$flag, out of a move-result's reach")

    val flow = ControlFlow.of(render)
    val checks = code.indices.filter {
        code[it].opcode in setOf(Opcode.IF_EQZ, Opcode.IF_NEZ) && (code[it] as OneRegisterInstruction).registerA == flag &&
            kept in render.writersReaching(it, flag)
    }
    if (checks.size < 2) refuse("$where checks v$flag ${checks.size} times after the answer, not two or more")
    if (checks.any { render.writersReaching(it, flag) != listOf(kept) }) refuse("$where sets v$flag another way before a check")
    val at = kept + 1
    if (flow.normal[kept] != listOf(at)) refuse("$where doesn't run straight on from v$flag's write")
    for (index in code.indices) {
        for (next in flow.normal[index] + flow.exceptional[index]) {
            if (next == at && index != kept) refuse("$where has a jump to instruction $at, where the hook goes")
        }
    }
    return ReplyRowTap(render, kept, flag)
}

/**
 * Right after the View more replies row reads which part of itself takes a tap, hand the
 * extension Facebook's answer and keep its own instead. The call takes the register as a range,
 * which reaches past v15.
 */
internal fun MutableMethod.tapWholeReplyRow(tap: ReplyRowTap) {
    addInstructions(
        tap.kept + 1,
        """
            invoke-static/range { v${tap.flag} .. v${tap.flag} }, $VIEW_MORE_REPLIES_TEXT_ONLY
            move-result v${tap.flag}
        """,
    )
}

/**
 * Code that goes in front of instruction [at] of a method. Its one jump, `:keep`, lands on that
 * instruction, so skipping the code runs Facebook's as it was.
 */
internal class Insertion(val at: Int, val smali: String)

/** What the Hide replies button adds to one method. */
internal class HideRepliesPart(val method: Method, val insertions: List<Insertion>)

private fun Method.code() = implementation?.instructions?.toList().orEmpty()

private fun FieldReference.smali() = "$definingClass->$name:$type"

private fun Instruction.madeType() =
    if (opcode == Opcode.NEW_INSTANCE) ((this as ReferenceInstruction).reference as TypeReference).type else null

private fun Instruction.targetRegister() = (this as OneRegisterInstruction).registerA

/**
 * Whether only the instruction before [at] runs into it, or for the first instruction nothing jumps
 * back to it, so nothing jumps past code put there. 587's reply sender switches first thing.
 */
internal fun ranIntoOnlyFromBefore(method: Method, at: Int): Boolean {
    val flow = ControlFlow.of(method)
    if (at == 0) return flow.instructions.indices.none { index -> 0 in flow.normal[index] || 0 in flow.exceptional[index] }
    return at > 0 && at in flow.normal[at - 1] && flow.instructions.indices.none { index ->
        index != at - 1 && (at in flow.normal[index] || at in flow.exceptional[index])
    }
}

/** [count] locals from v0 to v15 that nothing reads from instruction [at] on, leaving out [keep]. */
private fun lowFreeRegisters(method: Method, at: Int, count: Int, keep: Set<Int> = emptySet()): List<Int> {
    val free = lowRegistersFree(method, at, keep)
    if (free.size < count) refuse("${method.descriptor()} has ${free.size} free low registers at instruction $at, not $count")
    return free.take(count)
}

/** Every local register below v16 that nothing reads from instruction [at] on, minus [keep]. */
private fun lowRegistersFree(method: Method, at: Int, keep: Set<Int>): List<Int> {
    val live = RegisterLiveness.of(method).liveInto(at)
    return (0 until minOf(method.localRegisterCount(), 16)).filter { it !in live && it !in keep }
}

/** Refuses unless [register] holds at [at] what it holds at [readAt]: the same writes reach both. */
private fun Method.requireSameValue(at: Int, readAt: Int, register: Int) {
    if (writersReaching(at, register).toSet() != writersReaching(readAt, register).toSet()) {
        refuse("${descriptor()}: v$register holds something else at instruction $at than at $readAt")
    }
}

/**
 * Where the state takes an update, first thing: on the Hide replies number it writes the reply flag
 * false and returns. The switch's own number comes from the field Facebook reads it from.
 */
private fun hideInState(update: Method, flag: FieldReference): Insertion {
    val where = update.descriptor()
    val code = update.code()
    val (switch, arms) = switchArms(update)
    if (HIDE_REPLIES in arms) refuse("$where already has an arm for $HIDE_REPLIES")
    val on = code[switch].targetRegister()
    val number = (switch - 1 downTo 0).map { code[it] }.firstOrNull { it.writes(on) }
        ?.takeIf { it.opcode == Opcode.IGET }?.field() ?: refuse("$where doesn't read its switch's number from a field")
    if (update.implementation!!.registerCount > 16) refuse("$where has its arguments out of an iget's reach")
    val (read, wanted) = lowFreeRegisters(update, 0, 2)
    return Insertion(
        0,
        """
            iget v$read, p1, ${number.smali()}
            const/16 v$wanted, $HIDE_REPLIES
            if-ne v$read, v$wanted, :keep
            const/4 v$read, 0x0
            iput-boolean v$read, p0, ${flag.smali()}
            return-void
        """,
    )
}

/**
 * The sender lambda's kind: the int field the sender switches on, the register holding the lambda
 * there, and the instruction where it's read ([readAt]), from which on that register holds the lambda.
 * Where the sender copied the lambda down first, [origin] is the parameter register it came from.
 */
internal class SenderKind(val field: FieldReference, val self: Int, val readAt: Int = 0, val origin: Int? = null)

/**
 * The field [sender] switches on first thing, and where the lambda is. Up to 586 the sender is the
 * lambda's own invoke, reading the field into the switch's register first thing. 589's Android 9
 * build (`LX/0bXx;->invoke`, 26 registers) copies the lambda into a low local first and reads the
 * field off the copy. 587 (arm64 `LX/0HDG;->A0C`) is a static (lambda, int) method of the lambda
 * switching on the int first thing; the lambda's invoke reads its one int field and hands it over
 * for every number its own switch leaves out, Hide replies' among them. [lambda] is the sender's class.
 */
internal fun senderKind(sender: Method, lambda: () -> ClassDef): SenderKind {
    val where = sender.descriptor()
    val code = sender.code()
    val switch = code.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }
    if (switch < 0) refuse("$where has no switch")
    val on = code[switch].targetRegister()
    val read = code[0].takeIf { it.opcode == Opcode.IGET }
    if (read != null && switch == 1 && (read as TwoRegisterInstruction).registerA == on) {
        return SenderKind(read.field()!!, read.registerB)
    }
    if (!AccessFlags.STATIC.isSet(sender.accessFlags) && switch == 2) {
        val words = sender.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
        val self = sender.implementation!!.registerCount - words - 1
        val copy = code[0].takeIf { it.opcode in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16) }
            as? TwoRegisterInstruction
        val copied = code[1].takeIf { it.opcode == Opcode.IGET } as? TwoRegisterInstruction
        if (copy != null && copy.registerB == self && copied != null && copied.registerB == copy.registerA && copied.registerA == on) {
            return SenderKind(code[1].field()!!, copy.registerA, readAt = 1, origin = self)
        }
    }
    val parameters = sender.parameterTypes.map { it.toString() }
    if (!AccessFlags.STATIC.isSet(sender.accessFlags) || parameters != listOf(sender.definingClass, "I") || switch != 0 ||
        on != sender.implementation!!.registerCount - 1
    ) {
        refuse("$where doesn't open on a switch over one of its fields")
    }
    val owner = lambda()
    val ints = owner.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "I" }
    val field = ints.singleOrNull() ?: refuse("${owner.type} has ${ints.size} int fields, not one kind")
    val handsOver = owner.methods.any { method ->
        val body = method.implementation?.instructions?.toList() ?: emptyList()
        body.indices.any { at ->
            val call = body[at].methodCall()
            call != null && call.definingClass == sender.definingClass && call.name == sender.name &&
                call.parameterTypes.map { it.toString() } == parameters && (0 until at).any { before ->
                    body[before].opcode == Opcode.IGET && body[before].field()?.let { it.definingClass == owner.type && it.name == field.name } == true &&
                        (body[before] as TwoRegisterInstruction).registerA == body[at].namedRegisters().getOrNull(1)
                }
        }
    }
    if (!handsOver) refuse("${owner.type} never hands $where its ${field.name}")
    return SenderKind(field, sender.implementation!!.registerCount - 2)
}

/**
 * The sender's arm for [EXPAND_REPLIES], and the two places that make it send Hide replies' number
 * when built with it. Where the number is handed to the build ([expand] has nothing inlined), the
 * second place swaps it. 589's factory sets the number itself, so the second place goes just past
 * the build and makes the update again with the number, the way the factory does.
 */
private fun hideInSender(sender: Method, senderKind: SenderKind, expand: ExpandUpdate): Pair<Int, List<Insertion>> {
    val where = sender.descriptor()
    val code = sender.code()
    val (switch, arms) = switchArms(sender)
    val kind = senderKind.field
    val on = code[switch].targetRegister()
    if (HIDE_REPLIES in arms) refuse("$where already has an arm for $HIDE_REPLIES")
    val self = senderKind.self
    if (on > 15 || self > 15) refuse("$where keeps its switch out of an if-ne's reach")

    val named = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == EXPAND_REPLIES }
    val start = arms.values.filter { it in 0..named }.maxOrNull() ?: refuse("$where has no arm reaching \"$EXPAND_REPLIES\"")
    val key = arms.filterValues { it == start }.keys.singleOrNull() ?: refuse("$where shares the arm sending \"$EXPAND_REPLIES\"")
    if (!ranIntoOnlyFromBefore(sender, switch)) refuse("$where has a jump to its switch")

    val build = expand.at
    val inlined = expand.inlined
    val number = code[build].namedRegisters().last()
    // With the number handed over, the hook goes in front of the build and swaps it. 589's arm
    // (arm64 `LX/0IIf;->invoke`) builds from the Object[] alone, so the hook goes past the
    // move-result, and on Hide replies makes the update again over what the factory made.
    // 590's Android 9 sender (`LX/0GhO;->A0H`, a static (lambda, int) method of four registers, read
    // 2026-12-13) makes the update in the lambda's own register right before the build, so there the
    // hook goes in front of that new-instance, where the lambda is still there and the number is set.
    val sameLambda = { index: Int ->
        sender.writersReaching(index, self).toSet() == sender.writersReaching(senderKind.readAt, self).toSet()
    }
    val overwrite = if (inlined == null && !sameLambda(build)) lambdaOverwrite(sender, build, self, number)?.takeIf(sameLambda) else null
    val at = overwrite ?: if (inlined == null) build else build + 2
    val made = if (inlined == null) number else code.getOrNull(build + 1)
        ?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT }?.targetRegister() ?: refuse("$where drops the update it builds")
    if (inlined == null && number > 255) refuse("$where builds its update with a number out of a const's reach")
    if (inlined != null && (number == made || number > 15 || made > 15)) {
        refuse("$where keeps the update it builds out of an invoke's reach")
    }
    val taken = setOf(number, made, self)
    if (!ranIntoOnlyFromBefore(sender, at)) refuse("$where has a jump to where it builds its update")
    // 589's Android 9 sender (`LX/0bXx;->invoke`) keeps the update its factory makes in the low copy
    // of the lambda, so past the build the kind is read off the parameter the copy was made from.
    val origin = senderKind.origin
    val lambdaFrom = when {
        sender.writersReaching(at, self).toSet() == sender.writersReaching(senderKind.readAt, self).toSet() -> null
        origin != null && sender.writersReaching(at, origin) == listOf(-1) -> origin
        else -> refuse("$where: v$self holds something else at instruction $at than at ${senderKind.readAt}")
    }

    val (wanted) = lowFreeRegisters(sender, switch, 1, setOf(on))
    // 585's Android 9 build sends from a merged lambda (`LX/0D8q;->invoke`) with one low register
    // free there, so the number is then compared by subtracting it, which needs no second register.
    // 588's arm (arm64 `LX/0HFT;->A0I`) has all three locals in use, but the switch's own number is
    // spent by then, so that argument can hold the kind.
    val spent = listOf(on).filter { it !in taken && it !in RegisterLiveness.of(sender).liveInto(at) }
    // In front of the lambda's overwrite nothing reads the lambda after the hook's own read, so its
    // register, a parameter that lowRegistersFree never offers, can carry the kind: 590's Android 9
    // sender has both its locals in use there (the Object[] and the number).
    val reused = listOf(self).filter { overwrite != null && it !in RegisterLiveness.of(sender).liveInto(at) }
    val free = (lowRegistersFree(sender, at, taken) + spent + reused).distinct()
    val read = free.firstOrNull() ?: refuse("$where has no free low register at instruction $at")
    // With the number inlined, [number] is the Object[] the factory took, and [read] carries Hide
    // replies' number into the update once the kind has been compared.
    val send = when {
        inlined == null -> "const/16 v$number, $HIDE_REPLIES"
        inlined.name == "<init>" -> """
            const/16 v$read, $HIDE_REPLIES
            new-instance v$made, ${inlined.definingClass}
            invoke-direct { v$made, v$number, v$read }, $inlined
        """
        else -> """
            const/16 v$read, $HIDE_REPLIES
            invoke-static { v$number, v$read }, $inlined
            move-result-object v$made
        """
    }
    val compare = free.getOrNull(1)?.let { sent ->
        """
            const/16 v$sent, $HIDE_REPLIES
            if-ne v$read, v$sent, :keep
        """
    } ?: """
            add-int/lit16 v$read, v$read, -$HIDE_REPLIES
            if-nez v$read, :keep
        """
    val readKind = if (lambdaFrom == null) "iget v$read, v$self, ${kind.smali()}" else """
                move-object/from16 v$read, v$lambdaFrom
                iget v$read, v$read, ${kind.smali()}
            """
    return key to listOf(
        Insertion(
            switch,
            """
                const/16 v$wanted, $HIDE_REPLIES
                if-ne v$on, v$wanted, :keep
                const/16 v$on, $key
            """,
        ),
        Insertion(
            at,
            """
                $readKind
                $compare
                $send
            """,
        ),
    )
}

/**
 * Where [sender] writes over the lambda in [self] on the straight way into the update's [build]: the
 * one write of [self] that reaches the build, with each instruction from there on run into only from
 * the one before it and [number], the register the build reads the update's number from, already set
 * there. Null when it isn't so.
 */
private fun lambdaOverwrite(sender: Method, build: Int, self: Int, number: Int): Int? {
    val writer = sender.writersReaching(build, self).singleOrNull()?.takeIf { it in 0 until build } ?: return null
    val code = sender.code()
    if ((writer + 1..build).any { !ranIntoOnlyFromBefore(sender, it) }) return null
    if ((writer until build).any { code[it].writes(number) }) return null
    return writer
}

/** Whether [instruction] calls a static factory making a [type] from a context and an arm, as 589's (arm64 `LX/07cI;->A0y`). */
internal fun makesSender(instruction: Instruction, type: String): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val call = instruction.methodCall() ?: return false
    val parameters = call.parameterTypes.map(CharSequence::toString)
    return call.returnType == type && parameters.size == 2 && parameters[0].startsWith("L") && parameters[1] == "I"
}

/**
 * Where the comment draws an open thread, in front of its expanded section: a second collapsed
 * section, keyed so it never takes over the View replies row's state, that the row below turns into
 * Hide replies. It's filled from the registers Facebook's own collapsed block reads, none of them
 * written on the way to either place, with no inline preview rows. The extension gets the four
 * things the thread can be open for, because only one a tap opened can be closed.
 */
private fun hideRowInDraw(draw: Method, sender: Method, senderKey: Int, flag: FieldReference, collapsed: ClassDef, base: ClassDef): Insertion {
    val where = draw.descriptor()
    val code = draw.code()
    val flow = ControlFlow.of(draw)

    val runs = code.indices.filter { first ->
        (0..2).all { code.getOrNull(first + it)?.opcode == Opcode.IF_NEZ } && code.getOrNull(first + 3)?.opcode == Opcode.IF_EQZ &&
            (0..2).map { flow.normal[first + it].first() }.distinct().size == 1
    }
    val first = runs.singleOrNull() ?: refuse("$where has ${runs.size} runs of open checks, not one")
    val (opened, itself, kept) = (0..2).map { code[first + it].targetRegister() }
    val local = code[first + 3].targetRegister()
    val openAt = flow.normal[first].first()
    val open = code[openAt].takeIf { it.opcode == Opcode.CONST_16 && (it as NarrowLiteralInstruction).narrowLiteral == 1 }
        ?.targetRegister() ?: refuse("$where doesn't set a register for an open thread")

    val flagAt = draw.writersReaching(first, opened).singleOrNull() ?: refuse("$where sets v$opened more than one way")
    if (flagAt < 0) refuse("$where checks v$opened without setting it")
    val flagRead = if (flagAt > 0 && code[flagAt].opcode == Opcode.MOVE_FROM16) code[flagAt - 1] else code[flagAt]
    if (flagRead.opcode != Opcode.IGET_BOOLEAN || flagRead.field()?.sameAs(flag) != true) refuse("$where's first open check isn't the reply flag")

    val answer = draw.writersReaching(first + 2, kept).singleOrNull() ?: refuse("$where sets v$kept more than one way")
    val ask = (answer downTo maxOf(answer - 6, 2)).firstOrNull { index ->
        code[index].methodCall()?.let { it.returnType == OBJECT && it.parameterTypes.map(CharSequence::toString) == listOf(FUNCTION_1) } == true
    } ?: refuse("$where's third open check doesn't ask the comment's props")
    // 585's Android 9 build (`LX/0CBe;->A0j`) moves the question's number into a low register
    // between making the question and starting it, so one such move may sit between them.
    val number = code[ask - 1].namedRegisters().last()
    val moved = code[ask - 2].takeIf { it.opcode in INT_MOVES && (it as TwoRegisterInstruction).registerA == number } as TwoRegisterInstruction?
    val keptType = code.getOrNull(if (moved == null) ask - 2 else ask - 3)?.madeType()
        ?: refuse("$where doesn't make its question right before asking")
    val keptInit = code[ask - 1].methodCall()?.takeIf { it.definingClass == keptType && it.name == "<init>" }
        ?: refuse("$where doesn't make its question right before asking")
    val keptWhich = (if (moved == null) literalBefore(code, ask - 1, number) else literalBefore(code, ask - 2, moved.registerB))
        ?: refuse("$where makes its question with a number that isn't a literal")
    val props = code[ask].namedRegisters().first()

    val start = code.indices.singleOrNull { code[it].madeType() == collapsed.type }
        ?: refuse("$where doesn't make ${collapsed.type} once")
    val checks = code.indices.filter { index ->
        index > 0 && code[index].opcode == Opcode.IF_EQZ && code[index].targetRegister() == open && flow.normal[index - 1].firstOrNull() == start
    }
    val check = checks.singleOrNull() ?: refuse("$where checks an open thread ${checks.size} times next to its collapsed block, not once")
    val at = check + 1
    if (!ranIntoOnlyFromBefore(draw, at)) refuse("$where has a jump to instruction $at, where the Hide replies row goes")

    // Up to 586 a (section, context) builder holds the section while it's filled, and the section
    // is read back from it. 587 inlines the builder (arm64 `LX/0CuL;->A0w`): the section is started
    // bare and filled where it was made.
    val builderInit = code.getOrNull(start + 3)?.takeIf { it.opcode == Opcode.INVOKE_DIRECT }?.methodCall()
        ?.takeIf { it.name == "<init>" && it.parameterTypes.size == 2 && it.parameterTypes[0].toString() == collapsed.type }
    val bare = builderInit == null && code.getOrNull(start + 1)?.let { next ->
        next.opcode == Opcode.INVOKE_DIRECT && next.namedRegisters() == listOf(code[start].targetRegister()) &&
            next.methodCall()?.let { it.definingClass == collapsed.type && it.name == "<init>" && it.parameterTypes.isEmpty() } == true
    } == true
    if (builderInit == null && !bare) refuse("$where neither builds ${collapsed.type} through a builder nor starts it bare")
    val builderContext = builderInit?.let { code[start + 3].namedRegisters().last() }
    val component = if (builderInit == null) code[start].targetRegister() else {
        code[start + 4].takeIf { it.opcode == Opcode.IGET_OBJECT && it.field()?.type == collapsed.type }
            ?.let { (it as TwoRegisterInstruction).registerA } ?: refuse("$where doesn't read the section back from its builder")
    }
    val filledFrom = if (builderInit == null) start + 2 else start + 5
    val addAt = (filledFrom until code.size).firstOrNull { component in code[it].namedRegisters() && code[it].methodCall() != null }
        ?: refuse("$where never hands its collapsed section on")
    val add = code[addAt].methodCall()!!
    if (code[addAt].opcode != Opcode.INVOKE_VIRTUAL || add.returnType != "V" || add.parameterTypes.size != 1) {
        refuse("$where hands its collapsed section to ${add.descriptor()}")
    }
    val children = code[addAt].namedRegisters().first()

    // 589 makes the sender with a static (context, arm) factory that starts it with both (arm64
    // `LX/07cI;->A0y` making `LX/0IIf;`), so the hook calls the factory too.
    val makes = (start until addAt).filter { code[it].madeType() == sender.definingClass || makesSender(code[it], sender.definingClass) }
    val senderAt = makes.singleOrNull() ?: refuse("$where doesn't make ${sender.definingClass} once in its collapsed block")
    val factory = code[senderAt].opcode == Opcode.INVOKE_STATIC
    // Moves may sit between making the sender and starting it, the way one does before the question:
    // 586 moves the arm into a low register (`LX/09W9;->A0s` on arm64), 587 the context (arm64
    // `LX/0CuL;->A0w`). An argument is read where it was moved from.
    val senderStart = if (factory) senderAt else (senderAt + 1..senderAt + 3).firstOrNull { index ->
        code.getOrNull(index)?.methodCall()?.let { it.definingClass == sender.definingClass && it.name == "<init>" } == true
    }?.takeIf { index -> (senderAt + 1 until index).all { code[it].opcode in INT_MOVES || code[it].opcode in REFERENCE_MOVES } }
        ?: refuse("$where doesn't start ${sender.definingClass} right after making it")
    val senderInit = code[senderStart].methodCall()!!
    val moves = (senderAt + 1 until senderStart).map { code[it] as TwoRegisterInstruction to it }
    fun movedFrom(register: Int): Pair<Int, Int> {
        if (factory) {
            val writer = (senderAt - 1 downTo start).firstOrNull { code[it].writes(register) }
                ?.takeIf { code[it].opcode in INT_MOVES || code[it].opcode in REFERENCE_MOVES }
            return writer?.let { (code[it] as TwoRegisterInstruction).registerB to it } ?: (register to senderAt)
        }
        return moves.lastOrNull { it.first.registerA == register }?.let { (move, index) -> move.registerB to index } ?: (register to senderStart)
    }
    val senderArgs = code[senderStart].namedRegisters()
    if (senderArgs.size != (if (factory) 2 else 3)) refuse("$where doesn't start ${sender.definingClass} with its context and arm $senderKey")
    val (senderContext, contextReadAt) = movedFrom(senderArgs[senderArgs.size - 2])
    val arm = literalBefore(code, if (factory) senderAt else senderAt + 1, movedFrom(senderArgs.last()).first)
    val context = builderContext ?: senderContext
    if (senderContext != context || arm != senderKey) {
        refuse("$where doesn't start ${sender.definingClass} with its context and arm $senderKey")
    }

    if (base.methods.none { it.name == "setKey" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(STRING) }) {
        refuse("${base.type} has no setKey")
    }

    // Each register read and where Facebook reads it, so the value can be checked at the hook.
    val contextRead = if (builderInit == null) contextReadAt else start + 3
    val reads = mutableListOf(opened to first, itself to first + 1, local to first + 3, props to ask, context to contextRead, children to addAt)
    val fills = mutableListOf<Pair<FieldReference, (Int) -> String>>()
    var senderField: FieldReference? = null
    for (index in filledFrom until addAt) {
        val put = code[index]
        val move = when (put.opcode) {
            Opcode.IPUT -> "move/from16"
            Opcode.IPUT_OBJECT -> "move-object/from16"
            else -> continue
        }
        val field = put.field()?.takeIf { it.definingClass == collapsed.type } ?: continue
        if ((put as TwoRegisterInstruction).registerB != component) continue
        val source = put.registerA
        val writer = (index - 1 downTo start).firstOrNull { code[it].writes(source) }
        val written = writer?.let { code[it] }
        when {
            field.type == FUNCTION_0 -> senderField = field
            field.type == BOOLEAN_OBJECT -> fills += field to { x: Int -> "sget-object v$x, $BOOLEAN_OBJECT->FALSE:$BOOLEAN_OBJECT" }
            written == null -> {
                reads += source to index
                fills += field to { x: Int -> "$move v$x, v$source" }
            }
            written.opcode == Opcode.CHECK_CAST -> Unit
            written.opcode == Opcode.MOVE_OBJECT_FROM16 || written.opcode == Opcode.MOVE_FROM16 -> {
                val from = (written as TwoRegisterInstruction).registerB
                reads += from to writer
                fills += field to { x: Int -> "$move v$x, v$from" }
            }
            written.opcode == Opcode.ADD_INT_LIT8 -> {
                val from = (written as TwoRegisterInstruction).registerB
                val plus = (written as NarrowLiteralInstruction).narrowLiteral
                reads += from to writer
                fills += field to { x: Int -> "add-int/lit8 v$x, v$from, $plus" }
            }
            written.opcode == Opcode.MOVE_RESULT_OBJECT && code[writer - 1].opcode == Opcode.INVOKE_INTERFACE_RANGE -> {
                val from = code[writer - 1].namedRegisters().singleOrNull() ?: refuse("$where fills ${field.smali()} from a call with arguments")
                val call = code[writer - 1].methodCall()!!.descriptor()
                reads += from to writer - 1
                fills += field to { x: Int -> "invoke-interface/range {v$from .. v$from}, $call\nmove-result-object v$x" }
            }
            else -> refuse("$where fills ${field.smali()} from ${written.opcode}")
        }
    }
    val senderSlot = senderField ?: refuse("$where never hands its collapsed section a sender")

    reads.forEach { (register, readAt) -> draw.requireSameValue(at, readAt, register) }
    if (reads.any { (register, _) -> register > 255 }) refuse("$where reads something out of a move's reach")
    val (made, x, y, z) = lowFreeRegisters(draw, at, 4, reads.map { it.first }.toSet())
    val filled = fills.joinToString("\n") { (field, load) ->
        "${load(x)}\n${if (field.type == "I") "iput" else "iput-object"} v$x, v$made, ${field.smali()}"
    }
    val builder = builderInit?.let {
        """
            new-instance v$x, ${it.definingClass}
            move-object/from16 v$y, v$context
            invoke-direct {v$x, v$made, v$y}, ${it.descriptor()}
        """
    }.orEmpty()
    val startSender = if (factory) {
        """
            const/16 v$x, $HIDE_REPLIES
            move-object/from16 v$y, v$context
            invoke-static {v$y, v$x}, ${senderInit.descriptor()}
            move-result-object v$z
        """
    } else {
        """
            const/16 v$x, $HIDE_REPLIES
            new-instance v$z, ${sender.definingClass}
            move-object/from16 v$y, v$context
            invoke-direct {v$z, v$y, v$x}, ${senderInit.descriptor()}
        """
    }
    return Insertion(
        at,
        """
            const/16 v$x, $keptWhich
            new-instance v$z, $keptType
            invoke-direct {v$z, v$x}, ${keptInit.descriptor()}
            move-object/from16 v$y, v$props
            invoke-virtual {v$y, v$z}, ${code[ask].methodCall()!!.descriptor()}
            move-result-object v$z
            move/from16 v$made, v$opened
            move/from16 v$x, v$itself
            move-object/from16 v$y, v$local
            invoke-static {v$made, v$x, v$y, v$z}, $DRAWS_HIDE_REPLIES_ROW
            move-result v$made
            if-eqz v$made, :keep
            new-instance v$made, ${collapsed.type}
            invoke-direct {v$made}, ${collapsed.type}-><init>()V
$builder
$filled
$startSender
            iput-object v$z, v$made, ${senderSlot.smali()}
            const-string v$x, "$HIDE_REPLIES_KEY"
            invoke-virtual {v$made, v$x}, ${base.type}->setKey($STRING)V
            move-object/from16 v$y, v$children
            invoke-virtual {v$y, v$made}, ${add.descriptor()}
        """,
    )
}

/**
 * In the collapsed section, once its tap handler is wrapped and before its row is built: a section
 * sent Hide replies' sender builds its row with a count no real one has, -1, and a kind other than
 * the eye row's ([eyeKinds], the kinds the row itself loads). The row reads that count below.
 */
private fun hideRowInSection(collapsed: ClassDef, rowType: String, sender: Method, kind: FieldReference, eyeKinds: Set<String>): HideRepliesPart {
    val sections = collapsed.methods.filter { method -> method.code().any { it.madeType() == rowType } }
    val section = sections.singleOrNull() ?: refuse("${collapsed.type} makes $rowType in ${sections.size} methods, not one")
    val where = section.descriptor()
    val code = section.code()
    val made = code.indexOfFirst { it.madeType() == rowType }
    val init = (made + 1 until code.size).firstOrNull { index ->
        code[index].opcode == Opcode.INVOKE_DIRECT_RANGE && code[index].methodCall()?.let { it.definingClass == rowType && it.name == "<init>" } == true
    } ?: refuse("$where doesn't start its row with a range call")
    val parameters = code[init].methodCall()!!.parameterTypes.map(CharSequence::toString)
    if ("J" in parameters || "D" in parameters) refuse("$where starts its row with a wide argument")
    val countAt = parameters.indexOf("I")
    val kindAt = parameters.indexOf(INTEGER)
    if (countAt < 0 || kindAt < 0) refuse("$where starts its row without a count and a kind")
    val firstArgument = (code[init] as RegisterRangeInstruction).startRegister + 1
    val count = firstArgument + countAt
    val kindRegister = firstArgument + kindAt

    val handlers = code.indices.filter { index ->
        code[index].opcode == Opcode.IGET_OBJECT && code[index].field()?.let { it.definingClass == collapsed.type && it.type == FUNCTION_0 } == true
    }
    val handler = handlers.singleOrNull() ?: refuse("$where reads ${handlers.size} tap handlers, not one")
    val tap = (code[handler] as TwoRegisterInstruction).registerA
    if (tap > 15) refuse("$where keeps its tap handler out of an instance-of's reach")
    val wrapped = (made - 1 downTo 0).firstOrNull { index ->
        code[index].opcode == Opcode.INVOKE_DIRECT && code[index].methodCall()?.name == "<init>" && code[index].namedRegisters().let { it.size == 2 && it[1] == tap }
    } ?: refuse("$where doesn't wrap its tap handler before making its row")
    val at = wrapped + 1
    if (!ranIntoOnlyFromBefore(section, at)) refuse("$where has a jump to instruction $at, where the row's count goes")
    if (section.writersReaching(at, tap) != listOf(handler)) refuse("$where writes v$tap on the way to its row")
    if ((at until init).any { code[it].writes(count) || code[it].writes(kindRegister) }) refuse("$where sets its row's count or kind after wrapping its handler")

    val plain = code.filter { it.opcode == Opcode.SGET_OBJECT && it.targetRegister() == kindRegister }
        .mapNotNull { it.field() }.filter { it.type == INTEGER && it.smali() !in eyeKinds }.lastOrNull()
        ?: refuse("$where loads no kind for its row other than the row's own")
    val (free) = lowFreeRegisters(section, at, 1, setOf(tap, count, kindRegister))
    if (count > 255 || kindRegister > 255) refuse("$where keeps its row's count out of a const's reach")
    return HideRepliesPart(
        section,
        listOf(
            Insertion(
                at,
                """
                    instance-of v$free, v$tap, ${sender.definingClass}
                    if-eqz v$free, :keep
                    move-object v$free, v$tap
                    check-cast v$free, ${sender.definingClass}
                    iget v$free, v$free, ${kind.smali()}
                    add-int/lit16 v$free, v$free, -$HIDE_REPLIES
                    if-nez v$free, :keep
                    const/16 v$count, -1
                    sget-object v$kindRegister, ${plain.smali()}
                """,
            ),
        ),
    )
}

/**
 * Whether [instruction] calls a static (I)Z whose whole body tests its int above zero and answers a
 * literal either way, as 589's reply row does (arm64 `LX/0Amd;->A1T`). [classes] reads it.
 */
internal fun testsAboveZero(instruction: Instruction, classes: (Set<String>) -> Map<String, ClassDef>): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val call = instruction.methodCall() ?: return false
    if (call.returnType != "Z" || call.parameterTypes.map(CharSequence::toString) != listOf("I")) return false
    val test = classes(setOf(call.definingClass))[call.definingClass]?.methods?.firstOrNull {
        it.name == call.name && it.returnType == "Z" && it.parameterTypes.map(CharSequence::toString) == listOf("I")
    }?.implementation ?: return false
    val body = test.instructions.toList()
    val number = test.registerCount - 1
    return body.size <= 6 && body.count { it.opcode == Opcode.IF_GTZ || it.opcode == Opcode.IF_LEZ } == 1 &&
        body.any { (it.opcode == Opcode.IF_GTZ || it.opcode == Opcode.IF_LEZ) && it.targetRegister() == number } &&
        body.all { it.opcode in setOf(Opcode.CONST_4, Opcode.IF_GTZ, Opcode.IF_LEZ, Opcode.RETURN, Opcode.GOTO) }
}

/**
 * In the row's render, on a count below zero, which only [hideRowInSection] gives it: the words it
 * shows and speaks become Hide replies, once they're both picked, and its arrow points up.
 */
private fun hideWordsInRow(row: Method, classes: (Set<String>) -> Map<String, ClassDef>): List<HideRepliesPart> {
    val where = row.descriptor()
    val code = row.code()
    // The int field read that the first above-zero test reads alone: straight after it until 586, a
    // few constants later on 587 armeabi-v7a (LX/0CuL;->render). 589 hands the read to a static
    // (I)Z that makes the test (arm64 `LX/0Amd;->A1T`, true for none).
    fun intRead(index: Int, register: Int) = row.writersReaching(index, register).singleOrNull()
        ?.takeIf { it >= 0 && code[it].opcode == Opcode.IGET && code[it].field()?.type == "I" }
    val countRead = code.indices.firstNotNullOfOrNull { index ->
        when {
            code[index].opcode == Opcode.IF_GTZ -> intRead(index, code[index].targetRegister())
            testsAboveZero(code[index], classes) -> intRead(index, code[index].namedRegisters().single())
            else -> null
        }
    } ?: refuse("$where doesn't check a count above zero")
    val count = code[countRead].field()!!
    val self = (code[countRead] as TwoRegisterInstruction).registerB
    if (self > 15) refuse("$where keeps itself out of an iget's reach")

    val results = (countRead until code.size - 1).filter { index ->
        code[index].opcode == Opcode.INVOKE_STATIC && code[index + 1].opcode == Opcode.MOVE_RESULT_OBJECT &&
            code[index].methodCall()?.let { it.returnType == CHAR_SEQUENCE && it.parameterTypes.size == 2 && it.parameterTypes[1].toString() == "I" } == true
    }.map { it + 1 }
    val texts = results.map { code[it].targetRegister() }.distinct()
    if (texts.size < 2) refuse("$where picks its words in ${texts.size} registers, not two")
    val (words, spoken) = texts
    val lastSpoken = results.last { code[it].targetRegister() == spoken }
    // Right after the last spoken text, unless other arms pick it too and join further on (587 arm64
    // LX/0Cut;->render ends four String arms at one join): then the first place past that join only
    // the instruction before runs into, with every arm's spoken text reaching it and neither register
    // read on the way. Never a call's move-result: 589 arm64's arms join on a call (LX/0Cei;->render),
    // and words put between it and its result fail ART's verifier.
    val wordsAt = (lastSpoken + 2 until code.size).firstOrNull { index ->
        code[index].opcode !in CALL_RESULTS &&
        ranIntoOnlyFromBefore(row, index) && row.writersReaching(index, spoken).let { writers ->
            lastSpoken in writers && writers.all { it >= 0 && code[it].opcode == Opcode.MOVE_RESULT_OBJECT }
        }
    }?.takeIf { at ->
        (lastSpoken + 2 until at).all { index ->
            code[index].namedRegisters().none { it == words || it == spoken } ||
                (code[index].opcode == Opcode.MOVE_RESULT_OBJECT && code[index].targetRegister() == spoken)
        }
    } ?: refuse("$where has no place past its spoken text that only one instruction runs into")
    if (row.writersReaching(wordsAt, words).any { it < 0 || code[it].opcode != Opcode.MOVE_RESULT_OBJECT }) {
        refuse("$where can reach instruction $wordsAt without its words in v$words")
    }
    row.requireSameValue(wordsAt, countRead, self)

    fun downsIn(method: Method): List<Int> {
        val body = method.code()
        val loads = body.indices.filter { body[it].opcode == Opcode.SGET_OBJECT }
        val icons = classes(loads.mapNotNull { body[it].field()?.type }.toSet())
        return loads.filter { index ->
            val field = body[index].field()!!
            icons[field.type]?.let { enumConstant(it, CHEVRON_DOWN) } == field.toString()
        }
    }
    // 589 loads the arrow in a private helper the render calls (arm64 `LX/0Cei;->A08`), on the same row.
    val arrowMethod = if (downsIn(row).isNotEmpty()) row else {
        val called = code.filter { it.opcode == Opcode.INVOKE_DIRECT || it.opcode == Opcode.INVOKE_DIRECT_RANGE }
            .mapNotNull { it.methodCall() }.filter { it.definingClass == row.definingClass && it.name != "<init>" }
            .map { it.descriptor() }.toSet()
        val helpers = classes(setOf(row.definingClass))[row.definingClass]?.methods?.toList().orEmpty()
            .filter { it.descriptor() in called && downsIn(it).isNotEmpty() }
        helpers.singleOrNull() ?: refuse("$where loads the down arrow 0 times, and ${helpers.size} helpers it calls load it, not one")
    }
    val arrowWhere = arrowMethod.descriptor()
    val arrowCode = arrowMethod.code()
    val downs = downsIn(arrowMethod)
    val down = downs.singleOrNull() ?: refuse("$arrowWhere loads the down arrow ${downs.size} times, not once")
    val icon = arrowCode[down].field()!!.type
    val up = enumConstant(classes(setOf(icon)).getValue(icon), CHEVRON_UP) ?: refuse("$icon has no $CHEVRON_UP")
    val arrow = arrowCode[down].targetRegister()
    val arrowAt = down + 1
    if (!ranIntoOnlyFromBefore(arrowMethod, arrowAt)) refuse("$arrowWhere has a jump to instruction $arrowAt, where the row's arrow goes")
    val (forWords) = lowFreeRegisters(row, wordsAt, 1, setOf(self, words, spoken))
    if (words > 255 || spoken > 255 || arrow > 255) refuse("$where keeps its words or arrow out of a move's reach")
    val wordsHook = Insertion(
        wordsAt,
        """
            iget v$forWords, v$self, ${count.smali()}
            if-gez v$forWords, :keep
            invoke-static {}, $HIDE_REPLIES_WORDS
            move-result-object v$words
            move-object/from16 v$spoken, v$words
        """,
    )
    if (arrowMethod === row) {
        row.requireSameValue(arrowAt, countRead, self)
        val (forArrow) = lowFreeRegisters(row, arrowAt, 1, setOf(self, arrow))
        val arrowHook = Insertion(
            arrowAt,
            """
                iget v$forArrow, v$self, ${count.smali()}
                if-gez v$forArrow, :keep
                sget-object v$arrow, $up
            """,
        )
        return listOf(HideRepliesPart(row, listOf(wordsHook, arrowHook)))
    }
    // 589's helper writes over its own this before the arrow, so the count is read first thing into a
    // low local nothing writes on any way to the arrow, and the arrow tests that.
    if (AccessFlags.STATIC.isSet(arrowMethod.accessFlags)) refuse("$arrowWhere is static")
    val helperSelf = arrowMethod.localRegisterCount()
    val held = (0 until minOf(helperSelf, 16)).firstOrNull { it != arrow && arrowMethod.writersReaching(arrowAt, it) == listOf(-1) }
        ?: refuse("$arrowWhere has no low register nothing writes before its arrow")
    if (!ranIntoOnlyFromBefore(arrowMethod, 0)) refuse("$arrowWhere has a jump to its start")
    val read = if (helperSelf > 15) {
        """
            move-object/from16 v$held, v$helperSelf
            iget v$held, v$held, ${count.smali()}
        """
    } else {
        "iget v$held, v$helperSelf, ${count.smali()}"
    }
    return listOf(
        HideRepliesPart(row, listOf(wordsHook)),
        HideRepliesPart(
            arrowMethod,
            listOf(
                Insertion(0, read),
                Insertion(
                    arrowAt,
                    """
                        if-gez v$held, :keep
                        sget-object v$arrow, $up
                    """,
                ),
            ),
        ),
    )
}

/**
 * Everything the Hide replies button adds, read from [sender], the one method sending
 * [EXPAND_REPLIES], [flag], the reply flag, [draw], the comment section's draw, [collapsedHolders],
 * the classes loading [COLLAPSED_REPLIES], and [row], the View replies row's render. [draw] and
 * [row] are read as the hooks above left them, so the places found here are still good. Throws
 * naming what differs.
 */
internal fun findHideRepliesParts(
    sender: Method,
    flag: FieldReference,
    draw: Method,
    collapsedHolders: List<ClassDef>,
    row: Method,
    classes: (Set<String>) -> Map<String, ClassDef>,
): List<HideRepliesPart> {
    fun read(type: String) = classes(setOf(type))[type] ?: refuse("$type isn't in this APK")
    val named = collapsedHolders.filter { holder -> holder.methods.any { it.name == "<init>" && holdsString(it, COLLAPSED_REPLIES) } }
        .distinctBy { it.type }
    val collapsed = named.singleOrNull() ?: refuse("expected one class naming itself \"$COLLAPSED_REPLIES\", found ${named.size}")
    val expand = expandUpdate(sender, classes)
    val update = stateUpdate(read(flag.definingClass), expand.type)
    val senderKind = senderKind(sender) { read(sender.definingClass) }
    val (senderKey, senderHooks) = hideInSender(sender, senderKind, expand)
    val kind = senderKind.field
    val eyeKinds = row.code().filter { it.opcode == Opcode.SGET_OBJECT }.mapNotNull { it.field() }.filter { it.type == INTEGER }.map { it.smali() }.toSet()
    val base = collapsed.superclass ?: refuse("${collapsed.type} has no superclass")
    return listOf(
        HideRepliesPart(update, listOf(hideInState(update, flag))),
        HideRepliesPart(sender, senderHooks),
        HideRepliesPart(draw, listOf(hideRowInDraw(draw, sender, senderKey, flag, collapsed, read(base)))),
        hideRowInSection(collapsed, row.definingClass, sender, kind, eyeKinds),
    ) + hideWordsInRow(row, classes)
}

/** [findHideRepliesParts], with a build it doesn't fit keeping the rest of the patch and a warning saying why. */
internal fun hideRepliesParts(
    sender: Method,
    flag: FieldReference,
    draw: Method,
    collapsedHolders: List<ClassDef>,
    row: Method,
    classes: (Set<String>) -> Map<String, ClassDef>,
): List<HideRepliesPart>? = try {
    findHideRepliesParts(sender, flag, draw, collapsedHolders, row, classes)
} catch (failure: PatchException) {
    patchLog.warning("${failure.message}. The Hide replies button does nothing in this build")
    null
}

/** Puts [insertions] in, the last place first so the others' places stay good. */
internal fun MutableMethod.insertAll(insertions: List<Insertion>) {
    insertions.sortedByDescending { it.at }.forEach { insertion ->
        addInstructions(insertion.at, insertion.smali, ExternalLabel("keep", getInstruction(insertion.at)))
    }
}

/**
 * Where the video viewer's comment bar builds its buttons: its [render], the registers its sticker
 * and GIF buttons land in, [sticker] and [gif], the instruction the hook goes in front of, [at], and
 * a register nothing reads from there, [free].
 */
internal class ViewerButtons(val render: Method, val sticker: Int, val gif: Int, val at: Int, val free: Int)

/**
 * Whether [method] is a static label of the viewer's sticker button: it answers a String and holds
 * [VIEWER_STICKER] (587's render asks one for the button's name, arm64
 * `LX/0DrQ;->getStickerContentDescription(Context, FbUserSession)`). A string table, a static
 * `(I)String`, is not one.
 */
internal fun isStickerLabel(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
        method.returnType == "Ljava/lang/String;" && method.parameterTypes.map { it.toString() } != listOf("I") &&
        holdsString(method, VIEWER_STICKER)

/**
 * The classes outside the extension that may call a sticker label ([isStickerLabel]) among
 * [holders], the classes loading [VIEWER_STICKER]; empty when none of them has one.
 */
internal fun stickerLabelCallers(holders: List<ClassDef>): List<ClassDef> {
    val owners = holders.filter { owner -> owner.methods.any(::isStickerLabel) }.map { it.type }.toSet()
    if (owners.isEmpty()) return emptyList()
    val found = mutableListOf<ClassDef>()
    classDefForEachReferencing(types = owners) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES)) found += classDef
    }
    return found
}

/**
 * The video viewer's comment bar, from [holders], the classes loading [VIEWER_STICKER], and
 * [callers], classes that may ask one of their sticker labels ([isStickerLabel]) for it. Its
 * render is the one method naming [VIEWER_STICKER] (loading it, or from 587 calling a label) and
 * either [VIEWER_GIF] or, from 585 on, the constant [gifAction] (`Class->field:Type`, the enum's
 * [VIEWER_GIF_ACTION]). Each name is loaded once and handed to the next call, whose result, the
 * button, is moved straight into a register. 585 builds the GIF button's label between the
 * constant's load and its builder, so there the builder is the first call handed the constant, and
 * it must be the call the sticker's name went to. The hook goes after the later of the two, so it
 * must be reached only from there, neither button's register may be written in between, and a
 * local register other than theirs must be free there. Refuses unless each holds.
 */
internal fun viewerButtons(holders: List<ClassDef>, gifAction: String? = null, callers: List<ClassDef> = emptyList()): ViewerButtons {
    fun loads(method: Method, field: String) = method.implementation?.instructions?.any {
        it.opcode == Opcode.SGET_OBJECT && (it as ReferenceInstruction).reference.toString() == field
    } == true
    fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference
    val labels = holders.flatMap { owner -> owner.methods.filter(::isStickerLabel) }.map { it.descriptor() }.toSet()
    fun asksLabel(instruction: Instruction) = instruction.call()?.let { it.descriptor() in labels } == true
    fun namesSticker(method: Method) = !isStickerLabel(method) &&
        (holdsString(method, VIEWER_STICKER) || method.implementation?.instructions?.any(::asksLabel) == true)
    val renders = (holders + callers).distinctBy { it.type }.flatMap { it.methods }
        .filter { namesSticker(it) && (holdsString(it, VIEWER_GIF) || gifAction != null && loads(it, gifAction)) }
        .distinctBy { it.descriptor() }
    val render = renders.singleOrNull() ?: refuse(
        "expected one method naming \"$VIEWER_STICKER\" and \"$VIEWER_GIF\" (or loading ${gifAction ?: VIEWER_GIF_ACTION}), " +
            "found ${renders.size}",
    )
    val where = render.descriptor()
    val code = render.implementation!!.instructions.toList()
    val flow = ControlFlow.of(render)

    /**
     * The index of the move-result that keeps the button built by [call] from what [load] loads,
     * [what], with [passed] the instructions run between them (straight down unless a goto led there).
     */
    fun kept(load: Int, call: Int, what: String, passed: List<Int> = (load + 1 until call).toList()): Int {
        val named = (code[load] as OneRegisterInstruction).registerA
        if (passed.any { code[it].writes(named) } || named !in code[call].namedRegisters()) {
            refuse("$where doesn't hand $what to the call after it")
        }
        if (code.getOrNull(call + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) refuse("$where doesn't keep what it builds from $what")
        return call + 1
    }

    /**
     * The first call run after [load] and the instructions passed on the way there, going straight
     * down and following each goto: 590's bar (`LX/06mG;->render`) loads the sticker's name at its
     * end, as the fallback for a label a server switch turns off, and jumps back to the builder the
     * label goes to. Null when it ends first or comes back around.
     */
    fun runTo(load: Int): Pair<Int, List<Int>>? {
        val passed = mutableListOf<Int>()
        var at = load + 1
        while (at < code.size && at !in passed) {
            if (code[at].call() != null) return at to passed
            passed += at
            val jumps = code[at].opcode == Opcode.GOTO || code[at].opcode == Opcode.GOTO_16 || code[at].opcode == Opcode.GOTO_32
            at = if (jumps) flow.normal[at].singleOrNull() ?: return null else at + 1
        }
        return null
    }

    /**
     * The index of the move-result that keeps the button built from [name]: loaded as a string, or
     * for the sticker kept from a label's answer, the move-result straight after the call.
     */
    fun built(name: String): Int {
        val loads = code.indices.filter { at ->
            ((code[at] as? ReferenceInstruction)?.reference as? StringReference)?.string == name ||
                name == VIEWER_STICKER && at > 0 && code[at].opcode == Opcode.MOVE_RESULT_OBJECT && asksLabel(code[at - 1])
        }
        val load = loads.singleOrNull() ?: refuse("$where loads \"$name\" ${loads.size} times, not once")
        val (call, passed) = runTo(load) ?: refuse("$where makes nothing of \"$name\"")
        return kept(load, call, "\"$name\"", passed)
    }
    val stickerKept = built(VIEWER_STICKER)
    // 585 lost the GIF button's name; the enum constant the bar hands its builder stands in for it.
    val gifKept = if (holdsString(render, VIEWER_GIF)) built(VIEWER_GIF) else {
        val field = gifAction ?: refuse("$where doesn't name \"$VIEWER_GIF\" and no $VIEWER_GIF_ACTION constant was found")
        val builder = code[stickerKept - 1].call().toString()
        val gifLoads = code.indices.filter { code[it].opcode == Opcode.SGET_OBJECT && (code[it] as ReferenceInstruction).reference.toString() == field }
        val load = gifLoads.singleOrNull() ?: refuse("$where loads $field ${gifLoads.size} times, not once")
        val named = (code[load] as OneRegisterInstruction).registerA
        val call = (load + 1 until code.size).firstOrNull { code[it].call() != null && named in code[it].namedRegisters() }
            ?: refuse("$where makes nothing of $field")
        if (code[call].call().toString() != builder) refuse("$where hands $field to ${code[call].call()}, not the sticker's $builder")
        kept(load, call, field)
    }
    val sticker = (code[stickerKept] as OneRegisterInstruction).registerA
    val gif = (code[gifKept] as OneRegisterInstruction).registerA
    if (sticker == gif) refuse("$where keeps both buttons in v$gif")
    val at = maxOf(stickerKept, gifKept) + 1
    if (at >= code.size) refuse("$where ends with its buttons")
    if ((stickerKept + 1 until at).any { code[it].writes(sticker) } || (gifKept + 1 until at).any { code[it].writes(gif) }) {
        refuse("$where writes over a button before the hook")
    }

    for (index in code.indices) {
        for (next in flow.normal[index] + flow.exceptional[index]) {
            if (next == at && index != at - 1) refuse("$where has a jump to instruction $at, where the hook goes")
        }
    }
    if (flow.normal[at - 1] != listOf(at)) refuse("$where doesn't run straight from its buttons to instruction $at")
    val live = RegisterLiveness.of(render).liveInto(at)
    val free = (0 until render.localRegisterCount()).firstOrNull { it !in live && it != sticker && it != gif }
        ?: refuse("$where has no free local register at instruction $at")
    return ViewerButtons(render, sticker, gif, at, free)
}

/**
 * Once the video viewer's comment bar has built its sticker and GIF buttons, ask the extension,
 * and on a yes clear both registers, so the bar is put together without them. Every register the
 * hook names can be past v15, so the clears pick the form that reaches it.
 */
internal fun MutableMethod.holdViewerButtons(buttons: ViewerButtons) {
    fun clear(register: Int) = if (register < 16) "const/4 v$register, 0x0" else "const/16 v$register, 0x0"
    addInstructions(
        buttons.at,
        """
            invoke-static {}, $HOLDS_VIEWER_BUTTONS
            move-result v${buttons.free}
            if-eqz v${buttons.free}, :bar
            ${clear(buttons.sticker)}
            ${clear(buttons.gif)}
        """,
        ExternalLabel("bar", getInstruction(buttons.at)),
    )
}

/**
 * The render of the video viewer's whole comment bar: among [holders], the classes loading
 * [VIDEO_COMMENT_BAR], the one with a method building [buttons]' class, the box's inner row. Its
 * render names [VIDEO_COMMENT_BAR] and has the row render's name, parameters and return. Refuses
 * unless there's exactly one.
 */
internal fun videoCommentBar(holders: List<ClassDef>, buttons: Method): Method {
    val renders = videoCommentBarRenders(holders, buttons)
    return renders.singleOrNull()
        ?: refuse("expected one render naming \"$VIDEO_COMMENT_BAR\" in a class building ${buttons.definingClass}, found ${renders.size}")
}

/** Whether [method] makes an instance of [type]. */
private fun makes(method: Method, type: String) = method.implementation?.instructions?.any {
    it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == type
} == true

/** The candidates [videoCommentBar] picks from; none on 585, where the bar has no render of its own. */
internal fun videoCommentBarRenders(holders: List<ClassDef>, buttons: Method): List<Method> =
    holders.filter { holder -> holder.methods.any { makes(it, buttons.definingClass) } }
        .flatMap { methodsHolding(it, VIDEO_COMMENT_BAR) }
        .filter {
            it.name == buttons.name && it.returnType == buttons.returnType &&
                it.parameterTypes.map(CharSequence::toString) == buttons.parameterTypes.map(CharSequence::toString)
        }
        .distinctBy { it.descriptor() }

/**
 * Where 585 builds the video viewer's comment bar inline: [render], the player chrome's method that
 * builds it, [at], the one call the bar goes into alone, [bar], the register it sits in there, and
 * [free], a register nothing reads there.
 */
internal class InlineCommentBar(val render: Method, val at: Int, val bar: Int, val free: Int)

/**
 * 585's video comment bar, from [holders], the classes loading [VIDEO_COMMENT_BAR]. The bar has no
 * component of its own any more: a private method of the player chrome naming [VIDEO_COMMENT_BAR]
 * (585 `LX/08gJ;->A0C` arm64, `LX/08gO;->A0C` armv7) builds it from a static row builder of the
 * same class, the one making [buttons]' class (`A0D`), either bare or wrapped under that transition
 * key in a container of the builder's own return type. Every way leaves it in one register, which
 * holds a literal null where the player shows no bar, and that register goes alone into one call
 * (`LX/01A2;->A12`, a list of what isn't null). So the bar's call is the one call of one register
 * whose writers reaching it are a row builder's result, a literal null and new containers of that
 * type, nothing else, and it takes null already. The hook goes in front of it, so nothing may jump
 * there, and a local register other than the bar's must be free there. Refuses unless each holds.
 */
internal fun inlineCommentBar(holders: List<ClassDef>, buttons: Method): InlineCommentBar {
    val row = buttons.definingClass
    val found = holders.flatMap { holder ->
        val builders = holder.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) && makes(it, row) }
            .associateBy { it.descriptor() }
        if (builders.isEmpty()) return@flatMap emptyList()
        methodsHolding(holder, VIDEO_COMMENT_BAR).flatMap { method -> barCalls(method, builders) }
    }.distinctBy { "${it.render.descriptor()}@${it.at}" }
    return found.singleOrNull() ?: refuse(
        "expected one call taking alone the comment bar a method naming \"$VIDEO_COMMENT_BAR\" builds from a static " +
            "builder of $row, or nothing, found ${found.size}",
    )
}

/** In [method], each call [inlineCommentBar] could hook, given [builders], the bar row's static builders by descriptor. */
private fun barCalls(method: Method, builders: Map<String, Method>): List<InlineCommentBar> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    fun Instruction.builder() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.let { builders[it.descriptor()] }
    // The row builder's results, each the move-result-object right after a call to one.
    val results = code.indices.filter { it > 0 && code[it].opcode == Opcode.MOVE_RESULT_OBJECT && code[it - 1].builder() != null }
    if (results.isEmpty()) return emptyList()
    val containers = results.mapNotNull { code[it - 1].builder()?.returnType }.toSet()
    val where = method.descriptor()
    return code.indices.mapNotNull { at ->
        val call = code[at]
        if ((call as? ReferenceInstruction)?.reference !is MethodReference) return@mapNotNull null
        val registers = call.namedRegisters()
        if (registers.size != 1) return@mapNotNull null
        val bar = registers.single()
        val writers = method.writersReaching(at, bar)
        if (writers.none { it in results }) return@mapNotNull null
        // A null reaching the call means it already takes one, so clearing the bar is a way it knows.
        val nulls = writers.filter {
            it >= 0 && code[it].opcode in setOf(Opcode.CONST_4, Opcode.CONST_16) && (code[it] as NarrowLiteralInstruction).narrowLiteral == 0
        }
        val wrapped = writers.filter {
            it >= 0 && code[it].opcode == Opcode.NEW_INSTANCE && ((code[it] as ReferenceInstruction).reference as TypeReference).type in containers
        }
        if (nulls.isEmpty() || writers.any { it !in results && it !in nulls && it !in wrapped }) return@mapNotNull null

        val flow = ControlFlow.of(method)
        for (index in code.indices) {
            for (next in flow.normal[index] + flow.exceptional[index]) {
                if (next == at && index != at - 1) refuse("$where has a jump to instruction $at, where the comment bar's hook goes")
            }
        }
        if (at == 0 || flow.normal[at - 1] != listOf(at)) refuse("$where doesn't run straight into instruction $at")
        val live = RegisterLiveness.of(method).liveInto(at)
        if (bar > 255) refuse("$where hands the comment bar over in v$bar, past what a const can clear")
        val free = (0 until minOf(method.localRegisterCount(), 256)).firstOrNull { it !in live && it != bar }
            ?: refuse("$where has no free local register at instruction $at")
        InlineCommentBar(method, at, bar, free)
    }
}

/**
 * First thing where the video viewer's comment bar renders: on a yes from the extension it returns
 * nothing, so the Add a comment box under a full-screen video is gone with its outline (#213, from
 * @dijitalcozum's patch, which cleared only the box's button row). Asking at the start covers every
 * way out of the render, including the returns its jumps land on, which code put in front of a
 * return would be stepped past. Nothing local is live yet there, so v0 holds the answer.
 */
internal fun MutableMethod.hideVideoCommentComposer() {
    if (!returnType.startsWith("L")) refuse("${descriptor()} doesn't return an object")
    if (localRegisterCount() < 1) refuse("${descriptor()} has no local register for the hook")
    addInstructions(
        0,
        """
            invoke-static {}, $HIDES_VIDEO_COMMENT_COMPOSER
            move-result v0
            if-eqz v0, :bar
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("bar", getInstruction(0)),
    )
}

/**
 * Right before 585's player chrome hands its comment bar on: on a yes from the extension the bar's
 * register is cleared, so the chrome goes on as it does when it shows no bar, and the Add a comment
 * box under a full-screen video is gone with its outline (#213). The clear picks the form that
 * reaches the bar's register.
 */
internal fun MutableMethod.hideInlineCommentBar(bar: InlineCommentBar) {
    val clear = if (bar.bar < 16) "const/4 v${bar.bar}, 0x0" else "const/16 v${bar.bar}, 0x0"
    addInstructions(
        bar.at,
        """
            invoke-static {}, $HIDES_VIDEO_COMMENT_COMPOSER
            move-result v${bar.free}
            if-eqz v${bar.free}, :bar
            $clear
        """,
        ExternalLabel("bar", getInstruction(bar.at)),
    )
}
