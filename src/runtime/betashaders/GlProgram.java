package betashaders;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/** A tiny GLSL program wrapper. */
final class GlProgram {
    final int id;

    GlProgram(String vertex, String fragment) {
        int vs = compile(GL20.GL_VERTEX_SHADER, vertex);
        int fs = compile(GL20.GL_FRAGMENT_SHADER, fragment);
        id = GL20.glCreateProgram();
        GL20.glAttachShader(id, vs);
        GL20.glAttachShader(id, fs);
        GL20.glLinkProgram(id);
        if (GL20.glGetProgrami(id, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(id, 4096);
            GL20.glDeleteProgram(id);
            throw new IllegalStateException("link failed: " + log);
        }
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
    }

    private static int compile(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(s, 4096);
            GL20.glDeleteShader(s);
            throw new IllegalStateException((type == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment") + " shader: " + log);
        }
        return s;
    }

    /** Loads .minecraft/betashaders/<name> if present (for tweaking), else the copy inside minecraft.jar. */
    static String source(String name) throws IOException {
        File override = new File("betashaders", name);
        InputStream in = override.isFile() ? new FileInputStream(override)
            : GlProgram.class.getResourceAsStream("/betashaders/" + name);
        if (in == null) throw new IOException("missing shader " + name);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}
