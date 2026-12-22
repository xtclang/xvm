package org.xtclang.ecstasy.reflect;

import java.io.ByteArrayOutputStream;

import java.io.File;
import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

import java.util.List;

import org.xtclang.ecstasy.Exception;
import org.xtclang.ecstasy.Nullable;
import org.xtclang.ecstasy.Object;

import org.xtclang.ecstasy.collections.ArrayᐸObjectᐳ;
import org.xtclang.ecstasy.collections.ArrayᐸUInt8ᐳ;

import org.xtclang.ecstasy.temporal.Time;

import org.xtclang.ecstasy.text.String;
import org.xvm.asm.ConstantPool;
import org.xvm.asm.FileStructure;
import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.TypeConstant;

import org.xvm.javajit.Ctx;
import org.xvm.javajit.ModuleLoader;

/**
 * The native implementation of the interface {@link FileTemplate}
 */
public class nFileTemplate
        extends nComponentTemplate
        implements FileTemplate {

    /**
     * Create a {@link nFileTemplate} wrapping the specified {@link FileStructure}.
     */
    private nFileTemplate(Ctx ctx, FileStructure structure) {
        super(ctx, structure);
    }

    /**
     * The {@link TypeConstant type} for {@link nFileTemplate}.
     */
    public static final TypeConstant $xvmType;

    static  {
        ModuleLoader  loader = (ModuleLoader) nFileTemplate.class.getClassLoader();
        Ctx           ctx    = loader.getCtx();
        ConstantPool  pool   = ctx.pool();
        ClassConstant clz    = pool.ensureEcstasyClassConstant("reflect.FileTemplate");
        $xvmType = pool.ensureTerminalTypeConstant(clz);
    }

    @Override
    public TypeConstant $xvmType(Ctx ctx) {
        return $xvmType;
    }

    /**
     * The native getter method for the property:
     * {@code @RO ModuleTemplate mainModule}.
     */
    public ModuleTemplate mainModule$get(Ctx ctx) {
        return nModuleTemplate.$create(ctx, ((FileStructure) $component).getModule());
    }

    /**
     * The native getter method for the property:
     * {@code @RO Kind kind}.
     */
    public Kind kind$get(Ctx ctx) {
        return Kind.$convert(ctx, ((FileStructure) $component).getFileKind());
    }

    /**
     * The native getter method for the property:
     * {@code @RO String[] moduleNames}.
     */
    public ArrayᐸObjectᐳ moduleNames$get(Ctx ctx) {
        List<String> names = ((FileStructure) $component).buildFileInfo()
                .modules()
                .keySet()
                .stream()
                .map(name -> String.of(ctx, name))
                .toList();

        return ArrayᐸObjectᐳ.$makeStringArray(ctx, names);
    }

    /**
     * The primitive getter method for the property:
     * {@code @RO Boolean resolved}.
     */
    public boolean resolved$get$p(Ctx ctx) {
        return ((FileStructure) $component).isLinked();
    }

    /**
     * The native getter method for the property:
     * {@code @RO immutable Byte[] contents}.
     */
    public ArrayᐸUInt8ᐳ contents$get(Ctx ctx) {
        // TODO this needs optimizing as there is too much byte array copying
        //   both here and in ArrayᐸUInt8ᐳ.$makeArray
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        try {
            // TODO review - writeTo() renumbers constants, but generated JIT class names
            //  embed live constant pool indices. Instead we serialize a new copy of the
            //  FileStructure to preserve those indices.
            FileStructure copy = new FileStructure((FileStructure) $component);
            copy.writeTo(stream);
        } catch (IOException e) {
            throw Exception.$io(ctx, e.getMessage(), e);
        }
        return ArrayᐸUInt8ᐳ.$makeArray(ctx, stream.toByteArray());
    }

    /**
     * The native getter method for the property:
     * {@code @RO Time? created}.
     */
    public Object created$get(Ctx ctx) {
        File osFile = ((FileStructure) $component).getOSFile();
        if (osFile != null) {
            try {
                Path                path = osFile.toPath();
                BasicFileAttributes attr = Files.readAttributes(path, BasicFileAttributes.class);
                return Time.$fromMillis(ctx, attr.creationTime().toMillis());
            } catch (IOException e) {
                // TODO this exception is silently ignored in the interpreter, should we do the
                //  same here?
            }
        }
        return Nullable.Null.$INSTANCE;
    }

    // ----- JIT helper methods --------------------------------------------------------------------

    @Override
    protected TypeConstant $getChildType(Ctx ctx) {
        return nComponentTemplate.$xvmType;
    }

    /**
     * @return a {@link nFileTemplate} for the specified {@link FileStructure}.
     */
    public static nFileTemplate $create(Ctx ctx, FileStructure structure) {
        // TODO cache templates?
        return new nFileTemplate(ctx, structure);
    }
}
