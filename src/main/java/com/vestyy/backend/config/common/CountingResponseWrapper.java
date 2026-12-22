package com.vestyy.backend.config.common;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.Locale;

/** Counts application response bytes while forwarding output, without retaining the body. */
final class CountingResponseWrapper extends HttpServletResponseWrapper {
    private long bytesWritten;
    private ServletOutputStream stream;
    private boolean streamRequested;
    private boolean suppressFlush;
    private PrintWriter writer;
    private EncodingWriter encodingWriter;
    private String writerEncoding;

    CountingResponseWrapper(HttpServletResponse response) {
        super(response);
    }

    long getBytesWritten() {
        return bytesWritten;
    }

    /** Drains the writer's small encoding buffer without forcing the servlet response to commit. */
    void finishBody() {
        if (writer != null) {
            suppressFlush = true;
            try {
                writer.flush();
            } finally {
                suppressFlush = false;
            }
        }
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
        if (writer != null) throw new IllegalStateException("getWriter() has already been called");
        streamRequested = true;
        return countingStream();
    }

    @Override
    public PrintWriter getWriter() throws IOException {
        if (streamRequested) throw new IllegalStateException("getOutputStream() has already been called");
        if (writer == null) {
            writerEncoding = getCharacterEncoding();
            super.setCharacterEncoding(writerEncoding);
            encodingWriter = new EncodingWriter(countingStream(), Charset.forName(writerEncoding));
            writer = new PrintWriter(encodingWriter);
        }
        return writer;
    }

    @Override
    public void setCharacterEncoding(String charset) {
        if (writer == null) super.setCharacterEncoding(charset);
    }

    @Override
    public void setCharacterEncoding(Charset charset) {
        if (writer == null) super.setCharacterEncoding(charset);
    }

    @Override
    public void setContentType(String type) {
        super.setContentType(type);
        if (writer != null) super.setCharacterEncoding(writerEncoding);
    }

    @Override
    public void setLocale(Locale locale) {
        super.setLocale(locale);
        if (writer != null) super.setCharacterEncoding(writerEncoding);
    }

    @Override
    public void flushBuffer() throws IOException {
        finishBody();
        super.flushBuffer();
    }

    @Override
    public void resetBuffer() {
        super.resetBuffer();
        bytesWritten = 0;
        if (encodingWriter != null) encodingWriter.discardBuffer();
    }

    @Override
    public void reset() {
        super.reset();
        bytesWritten = 0;
        stream = null;
        streamRequested = false;
        writer = null;
        encodingWriter = null;
        writerEncoding = null;
    }

    @Override
    public void sendError(int status) throws IOException {
        sendError(status, null);
    }

    @Override
    public void sendError(int status, String message) throws IOException {
        super.sendError(status, message);
        bytesWritten = 0;
        if (encodingWriter != null) encodingWriter.discardBuffer();
    }

    @Override
    public void sendRedirect(String location) throws IOException {
        super.sendRedirect(location);
        bytesWritten = 0;
        if (encodingWriter != null) encodingWriter.discardBuffer();
    }

    private ServletOutputStream countingStream() throws IOException {
        if (stream == null) {
            ServletOutputStream delegate = super.getOutputStream();
            stream = new ServletOutputStream() {
                @Override
                public void write(int value) throws IOException {
                    delegate.write(value);
                    bytesWritten++;
                }

                @Override
                public void write(byte[] values, int offset, int length) throws IOException {
                    delegate.write(values, offset, length);
                    bytesWritten += length;
                }

                @Override
                public void flush() throws IOException {
                    if (!suppressFlush) delegate.flush();
                }

                @Override
                public void close() throws IOException {
                    delegate.close();
                }

                @Override
                public boolean isReady() {
                    return delegate.isReady();
                }

                @Override
                public void setWriteListener(WriteListener listener) {
                    delegate.setWriteListener(listener);
                }
            };
        }
        return stream;
    }

    /** Keeps existing PrintWriter references valid when resetBuffer discards pending characters. */
    private static final class EncodingWriter extends Writer {
        private final ServletOutputStream stream;
        private final Charset charset;
        private Writer delegate;

        private EncodingWriter(ServletOutputStream stream, Charset charset) {
            this.stream = stream;
            this.charset = charset;
            discardBuffer();
        }

        private void discardBuffer() {
            delegate = new OutputStreamWriter(stream, charset);
        }

        @Override
        public void write(char[] characters, int offset, int length) throws IOException {
            delegate.write(characters, offset, length);
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
