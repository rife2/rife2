/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.servlet;

import jakarta.servlet.http.HttpServletRequest;
import rife.config.RifeConfig;
import rife.engine.UploadedFile;
import rife.engine.exceptions.*;
import rife.tools.ArrayUtils;
import rife.tools.StringUtils;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses a {@code multipart/form-data} request body into parameters and
 * uploaded files, with the upload limits and the upload path of the
 * {@linkplain RifeConfig.EngineConfig engine configuration}.
 * <p>The files are temporary, {@link #close()} deletes them. When the body
 * can't be parsed, none are left behind.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class MultipartRequest implements AutoCloseable {
    private static final String CONTENT_TYPE_HEADER = "content-type";
    private static final String MULTIPART_CONTENT_TYPE = "multipart/form-data";
    private static final String BOUNDARY_PREFIX = "boundary=";
    private static final int BOUNDARY_PREFIX_LENGTH = BOUNDARY_PREFIX.length();
    private static final String CONTENT_DISPOSITION_PREFIX = "content-disposition: ";
    private static final int CONTENT_DISPOSITION_PREFIX_LENGTH = CONTENT_DISPOSITION_PREFIX.length();
    private static final String FIELD_NAME_PREFIX = "name=\"";
    private static final int FIELD_NAME_PREFIX_LENGTH = FIELD_NAME_PREFIX.length();
    private static final String FILENAME_PREFIX = "filename=\"";
    private static final int FILENAME_PREFIX_LENGTH = FILENAME_PREFIX.length();
    private static final String QUOTE = "\"";
    private static final String FORM_DATA_DISPOSITION = "form-data";
    private static final String DEFAULT_ENCODING = "UTF-8";

    private File uploadDirectory_ = null;

    private final String contentType_;
    private final byte[] parameterBuffer_;
    private final byte[] fileBuffer_;
    private String boundary_ = null;
    private InputStream input_ = null;
    private String encoding_ = DEFAULT_ENCODING;

    private final Map<String, String[]> parameters_;
    private final Map<String, UploadedFile[]> files_;

    // the maps are handed out, and an element can change them
    private final List<UploadedFile> savedFiles_ = new ArrayList<>();

    private boolean closingBoundary_ = false;
    private int partCount_ = 0;
    private long textSize_ = 0;
    private long filesSize_ = 0;

    MultipartRequest(HttpServletRequest request) throws MultipartRequestException {
        // Servlet 6.1 containers (Jakarta EE 11) process the multipart body themselves
        // when the request parameters are accessed, either consuming the input stream
        // or throwing an exception when no multipart configuration is present.
        // Since only the query string parameters are needed at this point, parse them
        // directly without touching the container's parameter API.
        this(contentType(request), request.getQueryString(), inputStream(request));
    }

    private static String contentType(HttpServletRequest request) {
        if (null == request) throw new IllegalArgumentException("request can't be null");

        // Access header two ways to work around WebSphere oddities
        var type_header = request.getHeader(CONTENT_TYPE_HEADER);
        var type_method = request.getContentType();

        // If one value is null, choose the other value
        if (null == type_header) {
            return type_method;
        }
        if (null == type_method) {
            return type_header;
        }
        // If neither value is null, choose the longer value
        return type_header.length() > type_method.length() ? type_header : type_method;
    }

    private static InputStream inputStream(HttpServletRequest request) {
        try {
            return request.getInputStream();
        } catch (IOException e) {
            throw new MultipartInputErrorException(e);
        }
    }

    /**
     * Parses a multipart body.
     *
     * @param contentType the content type of the request, with its boundary
     * @param input       the body of the request
     * @throws MultipartRequestException when the body can't be parsed or
     *                                   exceeds the upload limits
     * @since 1.11.0
     */
    public MultipartRequest(String contentType, InputStream input) throws MultipartRequestException {
        this(contentType, null, input);
    }

    private MultipartRequest(String contentType, String queryString, InputStream input) throws MultipartRequestException {
        if (null == input) throw new IllegalArgumentException("input can't be null");

        contentType_ = contentType;
        input_ = input instanceof BufferedInputStream ? input : new BufferedInputStream(input, 8 * 1024);
        parameters_ = extractQueryParameters(queryString);
        files_ = new LinkedHashMap<>();
        parameterBuffer_ = new byte[8 * 1024];
        fileBuffer_ = new byte[100 * 1024];

        uploadDirectory_ = createUploadDirectory();
        initialize();
        try {
            checkInputStart();
            readParts();
        } catch (Throwable e) {
            close();
            throw e;
        }
    }

    /**
     * Deletes the uploaded files that weren't moved somewhere else.
     *
     * @since 1.11.0
     */
    @Override
    public void close() {
        savedFiles_.forEach(UploadedFile::close);
    }

    /**
     * Checks whether a content type is the one of a multipart form.
     *
     * @param type the content type
     * @return {@code true} if it's {@code multipart/form-data}; or
     * <p>{@code false} otherwise
     * @since 1.11.0
     */
    public static boolean isValidContentType(String type) {
        return null != type &&
            type.toLowerCase().startsWith(MULTIPART_CONTENT_TYPE);
    }

    static Map<String, String[]> extractQueryParameters(String query) {
        var parameters = new LinkedHashMap<String, String[]>();
        if (null == query ||
            query.isEmpty()) {
            return parameters;
        }

        for (var pair : StringUtils.split(query, "&")) {
            if (pair.isEmpty()) {
                continue;
            }

            String name;
            String value;
            var index = pair.indexOf('=');
            if (-1 == index) {
                name = pair;
                value = "";
            } else {
                name = pair.substring(0, index);
                value = pair.substring(index + 1);
            }
            name = StringUtils.decodeUrl(name.replace('+', ' '));
            value = StringUtils.decodeUrl(value.replace('+', ' '));

            var values = parameters.get(name);
            if (null == values) {
                values = new String[]{value};
            } else {
                values = ArrayUtils.join(values, value);
            }
            parameters.put(name, values);
        }

        return parameters;
    }

    /**
     * Retrieves the parameters of the request.
     *
     * @return the parameters by name
     * @since 1.11.0
     */
    public Map<String, String[]> getParameterMap() {
        return parameters_;
    }

    /**
     * Retrieves the uploaded files of the request.
     *
     * @return the uploaded files by name
     * @since 1.11.0
     */
    public Map<String, UploadedFile[]> getFileMap() {
        return files_;
    }

    void setEncoding(String encoding) {
        assert encoding != null;

        encoding_ = encoding;
    }

    /**
     * Creates the upload directory when it doesn't exist yet, in a way that
     * only the user that runs the application can use it.
     * <p>This is an internal method, not intended to be used outside RIFE2.
     *
     * @return the upload directory
     * @throws MultipartInvalidUploadDirectoryException when it can't be used
     * @since 1.11.0
     */
    public static File createUploadDirectory() throws MultipartRequestException {
        var directory = new File(RifeConfig.engine().getFileUploadPath());
        if (!directory.exists()) {
            var parent = directory.getAbsoluteFile().getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            // the files keep their usual permissions, since those stay with
            // a file that the application moves or copies
            try {
                Files.createDirectory(directory.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                directory.mkdir();
            } catch (IOException e) {
                // another request can have created it, which is checked below
            }
        }

        if (!directory.exists() ||
            !directory.isDirectory() ||
            !directory.canWrite()) {
            throw new MultipartInvalidUploadDirectoryException(directory);
        }
        return directory;
    }

    private void initialize() throws MultipartRequestException {
        // ensure that the content-type is correct
        if (!isValidContentType(contentType_)) {
            throw new MultipartInvalidContentTypeException(contentType_);
        }

        // extract the boundary separator that is used by this request
        boundary_ = extractBoundary(contentType_);
        if (null == boundary_) {
            throw new MultipartMissingBoundaryException();
        }
    }

    // reads up to and including a newline, like ServletInputStream.readLine()
    private int readLine(byte[] buffer, int offset, int length) throws IOException {
        if (length <= 0) {
            return 0;
        }

        var count = 0;
        int c;
        while ((c = input_.read()) != -1) {
            buffer[offset++] = (byte) c;
            count++;
            if (c == '\n' || count == length) {
                break;
            }
        }
        return count > 0 ? count : -1;
    }

    private void checkInputStart() throws MultipartRequestException {
        // Read the first line, should be the first boundary
        var line = readLine();
        if (null == line) {
            throw new MultipartUnexpectedEndingException();
        }

        // Verify that the line is the boundary
        if (!isBoundary(line)) {
            throw new MultipartInvalidBoundaryException(boundary_, line);
        }
    }

    // anything that follows the closing boundary isn't part of the form
    private boolean isBoundary(String line) {
        if (!line.startsWith(boundary_)) {
            return false;
        }
        closingBoundary_ = line.startsWith("--", boundary_.length());
        return true;
    }

    private void readParts() throws MultipartRequestException {
        var more_parts = true;

        while (more_parts && !closingBoundary_) {
            more_parts = readNextPart();
        }
    }

    private String extractBoundary(String line) {
        // Use lastIndexOf() because IE 4.01 on Win98 has been known to send the
        // "boundary=" string multiple times.
        var index = line.lastIndexOf(BOUNDARY_PREFIX);

        if (-1 == index) {
            return null;
        }

        // start from after the boundary prefix
        var boundary = line.substring(index + BOUNDARY_PREFIX_LENGTH);
        if (boundary.startsWith("\"")) {
            // The boundary is enclosed in quotes, strip them
            index = boundary.lastIndexOf('"');
            boundary = boundary.substring(1, Math.max(1, index));
        }
        if (boundary.isEmpty()) {
            return null;
        }

        // The real boundary is always preceeded by an extra "--"
        boundary = "--" + boundary;

        return boundary;
    }

    private String readLine() throws MultipartRequestException {
        // the bytes of the whole line are decoded at once, so that a
        // character isn't cut in two at the edge of the buffer
        var line_bytes = new ByteArrayOutputStream();

        var result = 0;
        do {
            try {
                result = readLine(parameterBuffer_, 0, parameterBuffer_.length);
            } catch (IOException e) {
                throw new MultipartInputErrorException(e);
            }

            if (result != -1) {
                textSize_ += result;
                var text_limit = RifeConfig.engine().getMultipartTextSizeLimit();
                if (text_limit >= 0 && textSize_ > text_limit) {
                    throw new MultipartFormLimitException("The multipart request has more than " + text_limit + " bytes outside its files.");
                }
                line_bytes.write(parameterBuffer_, 0, result);
            }
        }
        while (result == parameterBuffer_.length && parameterBuffer_[result - 1] != '\n');

        // if nothing was read, the end of the stream must have been reached
        if (line_bytes.size() == 0) {
            return null;
        }

        StringBuilder line_buffer;
        try {
            line_buffer = new StringBuilder(line_bytes.toString(encoding_));
        } catch (UnsupportedEncodingException e) {
            throw new MultipartInputErrorException(e);
        }

        // Cut off the trailing \n or \r\n
        // It should always be \r\n but IE5 sometimes does just \n
        var line_length = line_buffer.length();
        if (line_length >= 2 &&
            '\r' == line_buffer.charAt(line_length - 2)) {
            // remove the trailing \r\n
            line_buffer.setLength(line_length - 2);
        } else if (line_length >= 1 &&
            '\n' == line_buffer.charAt(line_length - 1)) {
            // remove the trailing \n
            line_buffer.setLength(line_length - 1);
        }

        return line_buffer.toString();
    }

    private boolean readNextPart() throws MultipartRequestException {
        // Read the headers; they look like this (not all may be present):
        // Content-Disposition: form-data; name="field1"; filename="file1.txt"
        // Content-Type: type/subtype
        // Content-Transfer-Encoding: binary
        var headers = new ArrayList<String>();

        var line = readLine();
        // When no next line could be read, the end was reached.
        // IE4 on Mac sends an empty line at the end; treat that as the ending too.
        if (null == line ||
            (line.isEmpty())) {
            // No parts left, we're done
            return false;
        }

        // Read the following header lines we hit an empty line
        // A line starting with whitespace is considered a continuation;
        // that requires a little special logic.
        while (null != line &&
            (!line.isEmpty())) {
            String next_line = null;
            var header = new StringBuilder(line);
            var obtain_next_line = true;
            while (obtain_next_line) {
                next_line = readLine();

                if (next_line != null &&
                    (next_line.startsWith(" ") ||
                        next_line.startsWith("\t"))) {
                    header.append(next_line);
                } else {
                    obtain_next_line = false;
                }
            }
            // Add the line to the header list
            headers.add(header.toString());
            line = next_line;
        }

        if (line == null) {
            throw new MultipartUnexpectedEndingException();
        }

        var part_limit = RifeConfig.engine().getMultipartPartLimit();
        if (part_limit >= 0 && ++partCount_ > part_limit) {
            throw new MultipartFormLimitException("The multipart request has more than " + part_limit + " parts.");
        }

        String field_name = null;
        String file_name = null;
        var content_type = "text/plain";  // rfc1867 says this is the default

        String[] disposition_info = null;

        for (var headerline : headers) {
            if (headerline.toLowerCase().startsWith(CONTENT_DISPOSITION_PREFIX)) {
                // Parse the content-disposition line
                disposition_info = extractDispositionInfo(headerline);

                field_name = disposition_info[0];
                file_name = disposition_info[1];
            } else if (headerline.toLowerCase().startsWith(CONTENT_TYPE_HEADER)) {
                // Get the content type, or null if none specified
                var type = extractContentType(headerline);
                if (type != null) {
                    content_type = type;
                }
            }
        }

        if (null == file_name) {
            // This is a parameter
            var new_value = readParameter();
            var values = parameters_.get(field_name);
            String[] new_values = null;
            if (null == values) {
                new_values = new String[1];
            } else {
                new_values = new String[values.length + 1];
                System.arraycopy(values, 0, new_values, 0, values.length);
            }
            new_values[new_values.length - 1] = new_value;
            parameters_.put(field_name, new_values);
        } else {
            // This is a file
            if (file_name.isEmpty()) {
                // empty filename, probably an "empty" file param
                file_name = null;
            }

            var new_file = new UploadedFile(file_name, content_type);
            readAndSaveFile(new_file, field_name);
            var files = files_.get(field_name);
            UploadedFile[] new_files = null;
            if (null == files) {
                new_files = new UploadedFile[1];
            } else {
                new_files = new UploadedFile[files.length + 1];
                System.arraycopy(files, 0, new_files, 0, files.length);
            }
            new_files[new_files.length - 1] = new_file;
            files_.put(field_name, new_files);
        }

        return true;
    }

    private String[] extractDispositionInfo(String dispositionLine) throws MultipartRequestException {
        // Return the line's data as an array: disposition, name, filename, full filename
        var result = new String[3];
        var lowcase_line = dispositionLine.toLowerCase();
        String fieldname = null;
        String filename = null;
        String filename_full = null;

        // Get the content disposition, should be "form-data"
        var start = lowcase_line.indexOf(CONTENT_DISPOSITION_PREFIX);
        var end = lowcase_line.indexOf(";");
        if (-1 == start ||
            -1 == end) {
            throw new MultipartCorruptContentDispositionException(dispositionLine);
        }
        var disposition = lowcase_line.substring(start + CONTENT_DISPOSITION_PREFIX_LENGTH, end);
        if (!disposition.equals(FORM_DATA_DISPOSITION)) {
            throw new MultipartInvalidContentDispositionException(dispositionLine);
        }

        // Get the field name, start at last semicolon
        start = lowcase_line.indexOf(FIELD_NAME_PREFIX, end);
        end = lowcase_line.indexOf(QUOTE, start + FIELD_NAME_PREFIX_LENGTH);
        if (-1 == start ||
            -1 == end) {
            throw new MultipartCorruptContentDispositionException(dispositionLine);
        }
        fieldname = dispositionLine.substring(start + FIELD_NAME_PREFIX_LENGTH, end);

        // Get the filename, if given
        start = lowcase_line.indexOf(FILENAME_PREFIX, end + 2); // after quote and space
        end = lowcase_line.indexOf(QUOTE, start + FILENAME_PREFIX_LENGTH);
        if (start != -1 &&
            end != -1) {
            filename_full = dispositionLine.substring(start + FILENAME_PREFIX_LENGTH, end);
            filename = filename_full;

            // The filename may contain a full path.  Cut to just the filename.
            var last_slash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
            if (last_slash > -1) {
                // only take the filename (after the last slash)
                filename = filename.substring(last_slash + 1);
            }
        }

        // Return a String array: name, filename, full filename
        // empty filename denotes no file posted!
        result[0] = fieldname;
        result[1] = filename;
        result[2] = filename_full;

        return result;
    }

    private String extractContentType(String contentTypeLine) throws MultipartRequestException {
        String result = null;
        var lower_case_line = contentTypeLine.toLowerCase();

        // Get the content type, if any
        if (lower_case_line.startsWith(CONTENT_TYPE_HEADER)) {
            var separator_location = lower_case_line.indexOf(' ');
            if (-1 == separator_location) {
                throw new MultipartCorruptContentTypeException(contentTypeLine);
            }
            result = lower_case_line.substring(separator_location + 1);
        } else if (!lower_case_line.isEmpty()) {
            // no content type, so should be empty
            throw new MultipartCorruptContentTypeException(contentTypeLine);
        }

        return result;
    }

    private String readParameter() throws MultipartRequestException {
        var result = new StringBuilder();
        String line = null;
        while ((line = readLine()) != null) {
            if (isBoundary(line)) {
                break;
            }
            // add the \r\n in case there are many lines
            result.append(line).append("\r\n");
        }
        if (null == line) {
            throw new MultipartUnexpectedEndingException();
        }

        // nothing read
        if (result.isEmpty()) {
            return null;
        }

        // cut off the last line's \r\n
        result.setLength(result.length() - 2);

        return result.toString();
    }

    private void readAndSaveFile(UploadedFile file, String name) throws MultipartRequestException {
        assert file != null;

        File tmp_file;
        try {
            tmp_file = File.createTempFile("upl", ".tmp", uploadDirectory_);
        } catch (IOException e) {
            throw new MultipartFileErrorException(name, e);
        }

        var saved = false;
        try {
            saved = saveFile(file, name, tmp_file);
        } finally {
            if (!saved && !tmp_file.delete()) {
                tmp_file.deleteOnExit();
            }
        }
        if (saved) {
            file.setTempFile(tmp_file);
            savedFiles_.add(file);
        }
    }

    // returns false when the file is too large, and reads the rest of it anyway
    private boolean saveFile(UploadedFile file, String name, File tempFile) throws MultipartRequestException {
        BufferedOutputStream output = null;
        try {
            output = new BufferedOutputStream(Files.newOutputStream(tempFile.toPath()), 8 * 1024); // 8K
        } catch (IOException e) {
            throw new MultipartFileErrorException(name, e);
        }

        long downloaded_size = 0;
        var result = -1;
        String line = null;
        var line_length = 0;

        // ServletInputStream.readLine() has the annoying habit of
        // adding a \r\n to the end of the last line.
        // Since we want a byte-for-byte transfer, we have to cut those chars.
        var rnflag = false;
        var crflag = false;
        try {
            var boundary_found = false;
            while ((result = readFileLine()) != -1) {
                // Check for boundary
                if (result > 2 &&
                    '-' == fileBuffer_[0] &&
                    '-' == fileBuffer_[1]) {
                    // quick pre-check
                    try {
                        line = new String(fileBuffer_, 0, result, encoding_);
                    } catch (UnsupportedEncodingException e) {
                        throw new MultipartFileErrorException(name, e);
                    }

                    if (isBoundary(line)) {
                        boundary_found = true;
                        break;
                    }
                }

                // a \r that ended a full buffer and the \n that follows it
                // are the line break before the boundary when that comes next
                // the line breaks that were held back count once written
                var breaks = 0;
                if (crflag) {
                    crflag = false;
                    if (1 == result && '\n' == fileBuffer_[0]) {
                        rnflag = true;
                        continue;
                    }
                    if (output != null) {
                        output.write('\r');
                        breaks += 1;
                    }
                }

                // Are we supposed to write \r\n for the last iteration?
                if (rnflag &&
                    output != null) {
                    output.write('\r');
                    output.write('\n');
                    breaks += 2;
                    rnflag = false;
                }

                // postpone any ending \r\n
                if (result >= 2 &&
                    '\r' == fileBuffer_[result - 2] &&
                    '\n' == fileBuffer_[result - 1]) {
                    line_length = result - 2; // skip the last 2 chars
                    rnflag = true;  // make a note to write them on the next iteration
                } else if (result == fileBuffer_.length &&
                           '\r' == fileBuffer_[result - 1]) {
                    line_length = result - 1;
                    crflag = true;
                } else {
                    line_length = result;
                }

                // increase size count
                if (output != null &&
                    RifeConfig.engine().getFileUploadSizeCheck()) {
                    downloaded_size += breaks + line_length;

                    if (downloaded_size > RifeConfig.engine().getFileUploadSizeLimit()) {
                        file.setSizeExceeded(true);
                        output.close();
                        output = null;
                        if (RifeConfig.engine().getFileUploadSizeException()) {
                            throw new MultipartFileTooBigException(name, RifeConfig.engine().getFileUploadSizeLimit());
                        }
                        // the rest is only read, so what was written makes place
                        try (var emptied = Files.newOutputStream(tempFile.toPath())) {
                            downloaded_size = 0;
                        }
                    } else if (filesSize_ + downloaded_size > RifeConfig.engine().getFileUploadTotalSizeLimit()) {
                        throw new MultipartFilesTooBigException(RifeConfig.engine().getFileUploadTotalSizeLimit());
                    }
                }

                // write the content
                if (output != null) {
                    output.write(fileBuffer_, 0, line_length);
                }
            }
            if (!boundary_found) {
                throw new MultipartUnexpectedEndingException();
            }
        } catch (IOException e) {
            throw new MultipartFileErrorException(name, e);
        } finally {
            try {
                if (output != null) {
                    output.close();
                }
            } catch (IOException e) {
                throw new MultipartFileErrorException(name, e);
            }
        }

        filesSize_ += downloaded_size;
        return output != null;
    }

    // a client that stops sending isn't a file that can't be saved
    private int readFileLine() throws MultipartRequestException {
        try {
            return readLine(fileBuffer_, 0, fileBuffer_.length);
        } catch (IOException e) {
            throw new MultipartInputErrorException(e);
        }
    }
}
