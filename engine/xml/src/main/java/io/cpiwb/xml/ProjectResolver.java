package io.cpiwb.xml;

import io.cpiwb.xml.compat.SaxonCompat;
import net.sf.saxon.Configuration;
import net.sf.saxon.trans.XPathException;
import org.w3c.dom.ls.LSInput;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.EntityResolver;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerException;
import javax.xml.transform.URIResolver;
import javax.xml.transform.sax.SAXSource;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolves {@code xsl:include}, {@code xsl:import}, {@code document()}, {@code unparsed-text()},
 * external entities and XSD includes inside a project, like resources inside an iFlow. Lookup order:
 * unsaved editor buffers ({@code resources}), then files below {@code baseDir}. Everything else
 * (network, files outside the project) is blocked, so a run never reads outside the project folder.
 * Every XML document a run parses goes through {@link #source}, whose parser resolves entities here.
 * Not covered: reflexive {@code java:} calls, which run JDK code (see {@link JavaExtensions}).
 */
public final class ProjectResolver implements URIResolver, LSResourceResolver, EntityResolver {

    /** Scheme used for documents that exist only in memory (no project folder). */
    public static final String MEMORY_BASE = "cpiwb:///";

    private final Path baseDir;
    private final Map<String, String> resources = new LinkedHashMap<>();
    /** Files read from disk with their modification time, for cache validation. */
    private final Map<Path, Long> filesRead = new LinkedHashMap<>();
    private ModuleListener moduleListener;

    @FunctionalInterface
    interface ModuleListener {
        void loaded(String systemId, String text) throws TransformerException;
    }

    /**
     * @param baseDir   project folder, may be null
     * @param resources relative path (e.g. {@code mappings/common.xsl}) to content
     */
    public ProjectResolver(Path baseDir, Map<String, String> resources) {
        this.baseDir = baseDir == null ? null : baseDir.toAbsolutePath().normalize();
        if (resources != null) {
            resources.forEach((k, v) -> this.resources.put(systemIdFor(k), v));
        }
    }

    /** System id for a project-relative path. */
    public String systemIdFor(String relativePath) {
        String rel = relativePath.replace('\\', '/');
        while (rel.startsWith("/")) {
            rel = rel.substring(1);
        }
        if (baseDir != null) {
            return baseDir.resolve(rel).normalize().toUri().toString();
        }
        return URI.create(MEMORY_BASE).resolve(encodePath(rel)).toString();
    }

    private static String encodePath(String rel) {
        return rel.replace(" ", "%20");
    }

    /** Called for every stylesheet module during compilation, before Saxon sees its content. */
    void setModuleListener(ModuleListener listener) {
        this.moduleListener = listener;
    }

    public Map<Path, Long> getFilesRead() {
        return filesRead;
    }

    /**
     * The resolver refused a file or address (outside the project, no project, the network). A file that is
     * merely missing is not one of these: what Saxon makes of that is Saxon's own behaviour.
     */
    public static final class AccessRefused extends TransformerException {
        AccessRefused(String message) {
            super(message);
        }
    }

    /** Returns the content for an absolute system id, or throws if it is outside the project. */
    public String load(String systemId) throws TransformerException {
        return load(systemId, null);
    }

    /**
     * Like {@link #load(String)}; files are decoded with {@code charset} (editor buffers are text already), or
     * without one as XML: in the encoding their XML declaration names, else UTF-8.
     */
    public String load(String systemId, java.nio.charset.Charset charset) throws TransformerException {
        String normalized = normalize(systemId);
        String mem = resources.get(normalized);
        if (mem != null) {
            return io.cpiwb.core.TextFiles.withoutBom(mem);
        }
        URI uri = URI.create(normalized);
        if ("file".equals(uri.getScheme()) && baseDir != null) {
            Path p = Paths.get(uri).normalize();
            if (!p.startsWith(baseDir)) {
                throw new AccessRefused("Access outside the project folder is blocked: " + p);
            }
            if (!io.cpiwb.core.ProjectPaths.inside(baseDir, p)) {
                throw new AccessRefused("Access outside the project folder is blocked: " + p
                        + " (a symbolic link leads outside)");
            }
            try {
                filesRead.put(p, Files.getLastModifiedTime(p).toMillis());
                return charset == null ? io.cpiwb.core.TextFiles.readSource(p)
                        : io.cpiwb.core.TextFiles.withoutBom(Files.readString(p, charset));
            } catch (java.io.IOException | IllegalArgumentException e) {
                throw new TransformerException("Cannot read " + p + ": " + e.getMessage());
            }
        }
        // A relative reference without a project ("cpiwb:/x.xsl": URI resolution writes no empty authority).
        boolean memory = "cpiwb".equals(uri.getScheme());
        if (memory || "file".equals(uri.getScheme())) {
            throw new AccessRefused("No project folder: cannot load " + (memory ? uri.getPath().replaceFirst("^/+", "") : normalized)
                    + ". Open a project that holds the file.");
        }
        throw new AccessRefused("Access to '" + normalized + "' is blocked (the simulator works offline)");
    }

    private static String normalize(String systemId) {
        try {
            URI u = URI.create(systemId.replace(" ", "%20")).normalize();
            if ("file".equals(u.getScheme())) {
                return Paths.get(u).normalize().toUri().toString();
            }
            return u.toString();
        } catch (IllegalArgumentException e) {
            return systemId;
        }
    }

    public String resolveAgainst(String href, String base) {
        URI b = URI.create((base == null || base.isEmpty() ? (baseDir != null ? baseDir.toUri().toString() : MEMORY_BASE) : base)
                .replace(" ", "%20"));
        return b.resolve(href.replace(" ", "%20")).toString();
    }

    // ---------------------------------------------------------------- javax.xml.transform

    @Override
    public Source resolve(String href, String base) throws TransformerException {
        String abs = resolveAgainst(href, base);
        String content = load(abs);
        if (moduleListener != null) {
            moduleListener.loaded(abs, content);
        }
        return source(new InputSource(new StringReader(content)), abs);
    }

    /** A source whose parser loads external entities and DTDs through this resolver only. */
    public SAXSource source(InputSource in, String systemId) throws TransformerException {
        in.setSystemId(systemId);
        return new SAXSource(xmlReader(), in);
    }

    /** A namespace-aware SAX parser that resolves external entities and DTDs through this resolver. */
    public XMLReader xmlReader() throws TransformerException {
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(true);
            XMLReader r = f.newSAXParser().getXMLReader();
            r.setEntityResolver(this);
            return r;
        } catch (ParserConfigurationException | SAXException e) {
            throw new TransformerException("Cannot create an XML parser: " + e.getMessage(), e);
        }
    }

    // ---------------------------------------------------------------- org.xml.sax (external entities, DTDs)

    @Override
    public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
        if (systemId == null) {
            return null;
        }
        String abs = resolveAgainst(systemId, null);
        try {
            InputSource in = new InputSource(new StringReader(load(abs)));
            in.setSystemId(abs);
            in.setPublicId(publicId);
            return in;
        } catch (TransformerException e) {
            throw new SAXException("External entity '" + systemId + "': " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- Saxon: unparsed-text(), collection()

    /** The resolver of the run on this thread; Saxon's configuration-wide hooks below look it up. */
    private static final ThreadLocal<ProjectResolver> CURRENT = new ThreadLocal<>();

    /** Makes this resolver the one for {@code unparsed-text()} on this thread until {@link #end()}. */
    public void begin() {
        CURRENT.set(this);
    }

    public static void end() {
        CURRENT.remove();
    }

    /**
     * Routes {@code unparsed-text()} (and the functions built on it, like {@code json-doc()}) and the
     * external entities of documents Saxon parses itself ({@code parse-xml()}) to the resolver of the
     * current run, and blocks {@code collection()}. {@code unparsed-text()} without an encoding reads
     * UTF-8 (simulator assumption; the spec also allows guessing from the content).
     */
    public static void install(Configuration config) {
        config.setUnparsedTextURIResolver((URI uri, String encoding, Configuration c) -> {
            ProjectResolver r = CURRENT.get();
            if (r == null) {
                throw new XPathException("Access to '" + uri + "' is blocked: no run is active");
            }
            java.nio.charset.Charset charset;
            try {
                charset = encoding == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding);
            } catch (IllegalArgumentException e) {
                throw new XPathException("Unknown encoding '" + encoding + "'", "FOUT1190");
            }
            try {
                return new StringReader(r.load(r.resolveAgainst(uri.toString(), null), charset));
            } catch (TransformerException e) {
                throw new XPathException(e.getMessage(), "FOUT1170");
            }
        });
        SaxonCompat.setEntityResolver(config, (publicId, systemId) -> {
            ProjectResolver r = CURRENT.get();
            if (r == null) {
                throw new SAXException("External entity '" + systemId + "' is blocked: no run is active");
            }
            return r.resolveEntity(publicId, systemId);
        });
        config.setCollectionFinder((context, collectionURI) -> {
            throw new XPathException("UnsupportedInSimulator: collection() is not available ("
                    + (collectionURI == null ? "default collection" : collectionURI) + ")", "FODC0002");
        });
    }

    /**
     * XPath runs see no environment variables: {@code environment-variable()} would show the computer's
     * (tokens, paths) to an expression that came with an imported iFlow. XSLT keeps Saxon's default.
     */
    public static void hideEnvironment(Configuration config) {
        config.setConfigurationProperty(net.sf.saxon.lib.FeatureKeys.ENVIRONMENT_VARIABLE_RESOLVER,
                new net.sf.saxon.lib.EnvironmentVariableResolver() {
                    @Override
                    public java.util.Set<String> getAvailableEnvironmentVariables() {
                        return java.util.Set.of();
                    }

                    @Override
                    public String getEnvironmentVariable(String name) {
                        return null;
                    }
                });
    }

    // ---------------------------------------------------------------- XSD includes/imports

    @Override
    public LSInput resolveResource(String type, String namespaceURI, String publicId, String systemId, String baseURI) {
        if (systemId == null) {
            return null;
        }
        String abs = resolveAgainst(systemId, baseURI);
        try {
            return new StringInput(abs, publicId, load(abs));
        } catch (TransformerException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private static final class StringInput implements LSInput {
        private String systemId;
        private String publicId;
        private String data;

        StringInput(String systemId, String publicId, String data) {
            this.systemId = systemId;
            this.publicId = publicId;
            this.data = data;
        }

        @Override public Reader getCharacterStream() { return new StringReader(data); }
        @Override public void setCharacterStream(Reader r) { }
        @Override public InputStream getByteStream() { return new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)); }
        @Override public void setByteStream(InputStream b) { }
        @Override public String getStringData() { return data; }
        @Override public void setStringData(String s) { data = s; }
        @Override public String getSystemId() { return systemId; }
        @Override public void setSystemId(String s) { systemId = s; }
        @Override public String getPublicId() { return publicId; }
        @Override public void setPublicId(String p) { publicId = p; }
        @Override public String getBaseURI() { return systemId; }
        @Override public void setBaseURI(String b) { }
        @Override public String getEncoding() { return null; }
        @Override public void setEncoding(String e) { }
        @Override public boolean getCertifiedText() { return false; }
        @Override public void setCertifiedText(boolean c) { }
    }
}
