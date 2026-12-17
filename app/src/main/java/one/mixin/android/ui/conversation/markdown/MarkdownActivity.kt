package one.mixin.android.ui.conversation.markdown

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.print.PrintPdfCallback
import android.print.printPdf
import android.view.View
import androidx.activity.ComponentActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.noties.markwon.recycler.MarkwonAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import one.mixin.android.R
import one.mixin.android.databinding.ActivityMarkdownBinding
import one.mixin.android.databinding.ViewMarkdownBinding
import one.mixin.android.extension.createPdfTemp
import one.mixin.android.extension.createPostTemp
import one.mixin.android.extension.getOtherPath
import one.mixin.android.extension.indeterminateProgressDialog
import one.mixin.android.extension.isMixinUrl
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.openAsUrl
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.shareFile
import one.mixin.android.extension.toast
import one.mixin.android.ui.common.BaseActivity
import one.mixin.android.ui.conversation.link.LinkBottomSheetDialogFragment
import one.mixin.android.ui.forward.ForwardActivity
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.markdown.DefaultEntry
import one.mixin.android.util.markdown.MarkwonUtil
import one.mixin.android.util.markdown.SimpleEntry
import one.mixin.android.util.markdown.table.TableEntry
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.vo.ForwardAction
import one.mixin.android.vo.ForwardCategory
import one.mixin.android.vo.ForwardMessage
import one.mixin.android.vo.ShareCategory
import one.mixin.android.websocket.DataMessagePayload
import one.mixin.android.widget.BottomSheet
import one.mixin.android.widget.WebControlView
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.FencedCodeBlock
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.AttributesCustomizer
import org.intellij.markdown.html.DUMMY_ATTRIBUTES_CUSTOMIZER
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser
import java.io.IOException
import java.nio.charset.Charset

@AndroidEntryPoint
class MarkdownActivity : BaseActivity() {
    private lateinit var binding: ActivityMarkdownBinding
    private var markdown: String? = null
    private var attachment: DataMessagePayload? = null

    @SuppressLint("NotifyDataSetChanged")
    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMarkdownBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.control.mode = this.isNightMode()
        binding.control.callback =
            object : WebControlView.Callback {
                override fun onMoreClick() {
                    if (markdown != null) showBottomSheet()
                }

                override fun onCloseClick() {
                    finish()
                }
            }
        val adapter =
            MarkwonAdapter.builder(
                DefaultEntry(),
            ).include(
                FencedCodeBlock::class.java,
                SimpleEntry.create(
                    R.layout.item_markdown_code_block,
                    R.id.text,
                ),
            ).include(
                TableBlock::class.java,
                TableEntry.create { builder: TableEntry.Builder ->
                    builder
                        .tableLayout(R.layout.item_markdown_table_block, R.id.table_layout)
                        .textLayoutIsRoot(R.layout.item_markdown_cell)
                },
            ).build()
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.setHasFixedSize(true)
        binding.recyclerView.adapter = adapter
        val markwon =
            MarkwonUtil.getMarkwon(
                this,
                { link ->
                    if (link.isMixinUrl()) {
                        link.openAsUrl(
                            this@MarkdownActivity,
                            supportFragmentManager,
                            lifecycleScope,
                            currentConversation = intent.getStringExtra(CONVERSATION_ID),
                        ) {}
                    } else {
                        LinkBottomSheetDialogFragment.newInstance(link)
                            .showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
                    }
                },
                { link ->
                    WebActivity.show(this, link, intent.getStringExtra(CONVERSATION_ID))
                },
            )
        val fileUrl = intent.getStringExtra(FILE_URL)
        if (fileUrl == null) {
            val content = intent.getStringExtra(CONTENT) ?: return
            markdown = content
            adapter.setMarkdown(markwon, content)
            adapter.notifyDataSetChanged()
            return
        }
        lifecycleScope.launch {
            val fileName = requireNotNull(intent.getStringExtra(FILE_NAME))
            val loaded = withContext(Dispatchers.IO) {
                try {
                    // Leave heap for UTF-16 text, the CommonMark tree and rendered spans.
                    val inputBudget = Runtime.getRuntime().run { (maxMemory() - totalMemory() + freeMemory()) / 8 }
                    val uri = fileUrl.toUri()
                    if (uri.scheme == ContentResolver.SCHEME_FILE && uri.toFile().length() > inputBudget) return@withContext null
                    contentResolver.openInputStream(uri)?.source()?.buffer()?.use { source ->
                        if (source.request(inputBudget + 1)) return@use null
                        val file = DataMessagePayload(fileUrl, fileName, "text/markdown", source.buffer.size)
                        val content = source.readUtf8()
                        val document = withContext(Dispatchers.Default) { markwon.parse(content) }
                        Triple(content, file, document)
                    }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
            }
            if (loaded == null) {
                toast(R.string.File_error)
                finish()
                return@launch
            }
            val (content, file, document) = loaded
            attachment = file
            markdown = content
            adapter.setParsedMarkdown(markwon, document)
            adapter.notifyDataSetChanged()
        }
    }

    @SuppressLint("AutoDispose", "CheckResult")
    private fun showBottomSheet() {
        val builder = BottomSheet.Builder(this)
        val view =
            View.inflate(
                ContextThemeWrapper(this, R.style.Custom),
                R.layout.view_markdown,
                null,
            )
        val viewBinding = ViewMarkdownBinding.bind(view)
        builder.setCustomView(view)
        val bottomSheet = builder.create()
        viewBinding.forward.setOnClickListener {
            val message = attachment?.let {
                ForwardMessage(ForwardCategory.Data, GsonHelper.customGson.toJson(it))
            } ?: ForwardMessage(ShareCategory.Post, markdown ?: return@setOnClickListener)
            ForwardActivity.show(this, arrayListOf(message), ForwardAction.App.Resultless())
            bottomSheet.dismiss()
        }
        viewBinding.pdf.setOnClickListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                RxPermissions(this@MarkdownActivity)
                    .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    .autoDispose(stopScope)
                    .subscribe(
                        { granted ->
                            if (granted) {
                                savePdf {
                                    bottomSheet.dismiss()
                                }
                            } else {
                                this@MarkdownActivity.openPermissionSetting()
                            }
                        },
                        {
                            toast(R.string.Export_failed)
                        },
                    )
            } else {
                savePdf {
                    bottomSheet.dismiss()
                }
            }
        }
        viewBinding.save.setOnClickListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                RxPermissions(this)
                    .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    .subscribe(
                        { granted ->
                            if (granted) {
                                savePost {
                                    bottomSheet.dismiss()
                                }
                            } else {
                                openPermissionSetting()
                            }
                        },
                        {
                            toast(R.string.Export_failed)
                        },
                    )
            } else {
                savePost {
                    bottomSheet.dismiss()
                }
            }
        }
        bottomSheet.show()
    }

    private fun savePost(dismissAction: () -> Unit) {
        lifecycleScope.launch {
            val markdown = markdown ?: return@launch
            try {
                withContext(Dispatchers.IO) {
                    val path = getOtherPath()
                    val file = path.createPostTemp()
                    file.outputStream().writer().use { writer ->
                        writer.write(markdown)
                    }
                    withContext(Dispatchers.Main) {
                        this@MarkdownActivity.shareFile(file)
                    }
                }
            } catch (e: Exception) {
                toast(R.string.Export_failed)
            }
            dismissAction()
        }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    private fun savePdf(dismissAction: () -> Unit) =
        lifecycleScope.launch {
            val src = markdown ?: return@launch

            val dialog =
                indeterminateProgressDialog(message = R.string.Please_wait_a_bit).apply {
                    setCancelable(false)
                }
            dialog.show()
            binding.recyclerView.layoutManager?.smoothScrollToPosition(
                binding.recyclerView,
                null,
                binding.recyclerView.adapter?.itemCount ?: 0,
            )

            val pdfFile =
                this@MarkdownActivity.getOtherPath()
                    .createPdfTemp()
            val flavour = GFMFlavourDescriptor()
            val parsedTree = MarkdownParser(flavour, cancellationToken = CancellationToken.NonCancellable).buildMarkdownTreeFromString(src as CharSequence)
            val body =
                HtmlGenerator(src, parsedTree, flavour, true)
                    .generateHtml(HtmlTagRenderer(DUMMY_ATTRIBUTES_CUSTOMIZER, true))

            var pdfHtml =
                assets.open("pdf.html")
                    .source()
                    .buffer()
                    .readByteString()
                    .string(Charset.forName("utf-8"))
                    .replace("#body-placeholder", body)
            if (isNightMode()) {
                pdfHtml = pdfHtml.replace("pdf-light.css", "pdf-dark.css")
            }

            printPdf(
                this@MarkdownActivity,
                pdfHtml,
                pdfFile,
                object : PrintPdfCallback {
                    override fun onSuccess() {
                        this@MarkdownActivity.shareFile(pdfFile)
                        dismissAction.invoke()
                        dialog.dismiss()
                    }

                    override fun onFailure(error: CharSequence?) {
                        dialog.dismiss()
                        toast(R.string.Export_failed)
                    }
                },
            )
        }

    inner class HtmlTagRenderer(
        private val customizer: AttributesCustomizer,
        private val includeSrcPositions: Boolean,
    ) : HtmlGenerator.TagRenderer {
        override fun openTag(
            node: ASTNode,
            tagName: CharSequence,
            vararg attributes: CharSequence?,
            autoClose: Boolean,
        ): CharSequence {
            return buildString {
                append("<$tagName")
                for (attribute in customizer.invoke(node, tagName, attributes.asIterable())) {
                    if (attribute != null) {
                        append(" $attribute")
                    }
                }
                if (includeSrcPositions) {
                    append(" ${HtmlGenerator.getSrcPosAttribute(node)}")
                }

                if (autoClose) {
                    append(" />")
                } else {
                    append(">")
                }
            }
        }

        override fun closeTag(tagName: CharSequence): CharSequence = "</$tagName>"

        override fun printHtml(html: CharSequence): CharSequence {
            return if (html == "<details>") {
                "<details open>"
            } else {
                html
            }
        }
    }

    companion object {
        private const val CONTENT = "content"
        private const val CONVERSATION_ID = "conversation_id"
        private const val FILE_URL = "file_url"
        private const val FILE_NAME = "file_name"

        fun showFileIfMarkdown(
            context: ComponentActivity,
            name: String?,
            conversationId: String,
            absolutePath: () -> String?,
        ): Boolean {
            if (name?.endsWith(".md", ignoreCase = true) != true) return false
            context.lifecycleScope.launch {
                val fileUrl = withContext(Dispatchers.IO) {
                    try {
                        absolutePath()
                    } catch (_: NoSuchElementException) {
                        null
                    } catch (_: SecurityException) {
                        null
                    }
                }
                if (fileUrl == null) {
                    toast(R.string.File_does_not_exist)
                    return@launch
                }
                context.startActivity(
                    Intent(context, MarkdownActivity::class.java).apply {
                        putExtra(FILE_URL, fileUrl)
                        putExtra(FILE_NAME, name)
                        putExtra(CONVERSATION_ID, conversationId)
                    },
                )
            }
            return true
        }

        fun show(
            context: Context,
            content: String,
            conversationId: String? = null,
        ) {
            context.startActivity(
                Intent(context, MarkdownActivity::class.java).apply {
                    putExtra(CONTENT, content)
                    putExtra(CONVERSATION_ID, conversationId)
                },
            )
        }
    }
}
