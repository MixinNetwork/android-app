package one.mixin.android.util.mention

import android.graphics.Color
import android.widget.EditText
import androidx.collection.arraySetOf
import kotlinx.coroutines.runBlocking
import one.mixin.android.api.service.UserService
import one.mixin.android.db.AppDao
import one.mixin.android.db.MessageMentionDao
import one.mixin.android.db.UserDao
import one.mixin.android.session.Session
import one.mixin.android.util.GsonHelper
import one.mixin.android.vo.MentionUser
import one.mixin.android.vo.MessageMention
import one.mixin.android.vo.User
import one.mixin.android.widget.MentionEditText
import java.lang.Integer.max
import java.util.Stack
import java.util.regex.Pattern

fun mentionDisplay(string: CharSequence): Boolean {
    val matcher = mentionEndPattern.matcher(string)
    return matcher.find()
}

fun mentionEnd(string: String): String? {
    val matcher = mentionEndPattern.matcher(string)
    return if (matcher.find()) {
        matcher.group().replace(" ", "").replace("@", "")
    } else {
        null
    }
}

fun deleteMentionEnd(editText: EditText) {
    val text = editText.text
    val matcher = mentionEndPattern.matcher(text)
    if (matcher.find()) {
        editText.setText(text.removeRange(matcher.start(), matcher.end()))
        editText.setSelection(editText.text.length)
    }
}

fun mentionReplace(
    editText: MentionEditText,
    user: User,
    selectionEnd: Int,
) {
    val edit = editText.text ?: return
    val text = edit.substring(0, selectionEnd)
    val index = text.lastIndexOf("@")
    if (index >= 0) {
        val replaceText = "@${user.identityNumber} "
        val end = index + replaceText.length - 1
        edit.replace(index, max(text.length, index), replaceText)
        editText.mentionSet.add(user.identityNumber)
        editText.renderMention()
        editText.setSelection(end + 1)
    }
}

fun parseMentionData(
    text: String,
    messageId: String,
    conversationId: String,
    userDao: UserDao,
    messageMentionDao: MessageMentionDao,
    userId: String,
    onMentionInsert: ((MessageMention) -> Unit)? = null,
    resolveMissingUsers: (Set<String>) -> List<MentionUser> = { emptyList() },
): Pair<List<MentionUser>?, Boolean> {
    val matcher = mentionNumberPattern.matcher(text)
    val numbers = arraySetOf<String>()
    while (matcher.find()) {
        val identityNumber = matcher.group().replace("@", "").replace(" ", "")
        numbers.add(identityNumber)
    }
    if (numbers.isEmpty()) {
        return Pair(null, false)
    }
    val account = Session.getAccount()
    val localMentions = userDao.findUserByIdentityNumbers(numbers)
    val missingNumbers = numbers - localMentions.mapTo(mutableSetOf()) { it.identityNumber }
    val mentions =
        if (missingNumbers.isEmpty()) {
            localMentions
        } else {
            (localMentions + resolveMissingUsers(missingNumbers))
                .distinctBy { it.identityNumber }
        }
    if (mentions.isEmpty()) {
        return Pair(null, false)
    }
    val mentionData = GsonHelper.customGson.toJson(mentions)
    val mentionMe = userId != account?.userId && numbers.contains(account?.identityNumber)
    val mention = MessageMention(messageId, conversationId, mentionData, !mentionMe)
    if (onMentionInsert != null) {
        onMentionInsert(mention)
    } else {
        messageMentionDao.insert(mention)
    }
    return Pair(mentions, mentionMe)
}

fun resolveMentionUsers(
    identityNumbers: Set<String>,
    userService: UserService,
    userDao: UserDao,
    appDao: AppDao,
): List<MentionUser> =
    identityNumbers.mapNotNull { identityNumber ->
        try {
            val response = runBlocking { userService.searchSuspend(identityNumber) }
            val user = response.data?.takeIf { response.isSuccess && it.identityNumber == identityNumber } ?: return@mapNotNull null
            val fullName = user.fullName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            userDao.insertUpdate(user, appDao)
            MentionUser(user.identityNumber, fullName)
        } catch (e: Exception) {
            null
        }
    }

fun parseMentionData(
    text: String,
    userDao: UserDao,
): String? {
    val matcher = mentionNumberPattern.matcher(text)
    val numbers = arraySetOf<String>()
    while (matcher.find()) {
        val identityNumber = matcher.group().replace("@", "").replace(" ", "")
        numbers.add(identityNumber)
    }
    if (numbers.isEmpty()) {
        return null
    }
    val mentions = userDao.findUserByIdentityNumbers(numbers)
    if (mentions.isEmpty()) {
        return null
    }
    return GsonHelper.customGson.toJson(mentions)
}

fun rendMentionContent(
    text: String?,
    userMap: Map<String, String>?,
): String? {
    if (text == null || userMap == null) return text
    val matcher = mentionNumberPattern.matcher(text)
    val textStack = Stack<ReplaceData>()
    while (matcher.find()) {
        val number = matcher.group().substring(1)
        val name = userMap[number] ?: continue
        textStack.push(ReplaceData(matcher.start(), matcher.end(), "@$name"))
    }
    var result = text
    while (!textStack.empty()) {
        val replaceData = textStack.pop()
        result = result?.replaceRange(replaceData.start, replaceData.end, replaceData.replace)
    }
    return result
}

class ReplaceData(val start: Int, val end: Int, val replace: String)

private val mentionEndPattern by lazy {
    Pattern.compile("(?:\\s|^)@\\S*\$")
}

val mentionNumberPattern: Pattern by lazy {
    Pattern.compile("@[\\d]{4,}")
}

val MENTION_PRESS_COLOR by lazy { Color.parseColor("#665FA7E4") }
val MENTION_COLOR by lazy { Color.parseColor("#5FA7E4") }
