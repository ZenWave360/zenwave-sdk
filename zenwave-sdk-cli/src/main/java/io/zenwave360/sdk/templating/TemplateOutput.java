package io.zenwave360.sdk.templating;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public class TemplateOutput {

    private TemplateInput templateInput;
    private String targetFile;
    private String content;
    private Map<String, Object> context;
    private String mimeType;
    private boolean skipOverwrite = false;
    /** Verbatim bytes of a raw output ({@link TemplateInput#isRaw()}), null for rendered outputs. */
    private byte[] rawContent;
    /** The {@code forEach} this file is an element of, null if none. */
    private ForEach forEach;

    public TemplateOutput(String targetFile, String content) {
        this.targetFile = targetFile;
        this.content = content;
    }

    public TemplateOutput(String targetFile, String content, String mimeType) {
        this.targetFile = targetFile;
        this.content = content;
        this.mimeType = mimeType;
    }

    public TemplateOutput(String targetFile, String content, String mimeType, boolean skipOverwrite) {
        this.targetFile = targetFile;
        this.content = content;
        this.mimeType = mimeType;
        this.skipOverwrite = skipOverwrite;
    }

    public TemplateOutput(TemplateInput templateInput, String targetFile, Map<String, Object> context, String mimeType, boolean skipOverwrite) {
        this.templateInput = templateInput;
        this.targetFile = targetFile;
        this.context = context;
        this.mimeType = mimeType;
        this.skipOverwrite = skipOverwrite;
    }

    /** Raw output: {@code bytes} are written verbatim (no mime type, so formatters and overlays skip it). */
    public static TemplateOutput raw(String targetFile, byte[] bytes, boolean skipOverwrite) {
        TemplateOutput output = new TemplateOutput(targetFile, null, null, skipOverwrite);
        output.rawContent = bytes;
        return output;
    }

    public void merge(TemplateOutput templateOutput) {
        this.templateInput = templateOutput.getTemplateInput();
        this.targetFile = templateOutput.getTargetFile();
        this.content = templateOutput.content;
        this.context = templateOutput.getContext();
        this.mimeType = templateOutput.getMimeType();
        this.skipOverwrite = templateOutput.isSkipOverwrite();
        this.rawContent = templateOutput.rawContent;
    }

    ForEach getForEach() {
        return forEach;
    }

    void setForEach(ForEach forEach) {
        this.forEach = forEach;
    }

    public TemplateInput getTemplateInput() {
        return templateInput;
    }

    public String getTargetFile() {
        return targetFile;
    }

    /** Rendered content; for raw outputs the bytes decoded as UTF-8 (lossy for binary content, use {@link #getBytes()}). */
    public String getContent() {
        if (content == null && rawContent != null) {
            content = new String(rawContent, StandardCharsets.UTF_8);
        }
        return content;
    }

    public boolean isRaw() {
        return rawContent != null;
    }

    /** Bytes to write: the raw bytes, else the content as UTF-8; null if there is no content. */
    public byte[] getBytes() {
        if (rawContent != null) {
            return rawContent;
        }
        return content != null ? content.getBytes(StandardCharsets.UTF_8) : null;
    }

    /** True if {@code bytes} are valid UTF-8 without NUL characters (text), false for binary content. */
    public static boolean isText(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                return false;
            }
        }
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    public Map<String, Object> getContext() {
        return context;
    }

    public String getMimeType() {
        return mimeType;
    }

    public boolean isSkipOverwrite() {
        return skipOverwrite;
    }
}
