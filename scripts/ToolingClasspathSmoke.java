/**
 * Jetifier's JDOM on the settings classpath still parses trusted XML. JDOM is loaded by name, so this
 * compiles with nothing on the classpath and runs against the verified settings graph.
 */
public final class ToolingClasspathSmoke {
    public static void main(String[] args) throws Exception {
        Class<?> parser = Class.forName("org.jdom2.input.SAXBuilder");
        Object document = parser.getMethod("build", java.io.Reader.class).invoke(
                parser.getDeclaredConstructor().newInstance(), new java.io.StringReader("<smoke>compatible</smoke>"));
        Object root = document.getClass().getMethod("getRootElement").invoke(document);
        if (!"compatible".equals(root.getClass().getMethod("getText").invoke(root))) {
            throw new AssertionError("JDOM changed trusted XML content");
        }
        System.out.println("JDOM trusted XML parsing passed");
    }
}
