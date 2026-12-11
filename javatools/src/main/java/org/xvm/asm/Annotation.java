package org.xvm.asm;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import java.util.function.Consumer;

import org.xvm.asm.constants.ClassConstant;
import org.xvm.asm.constants.MethodConstant;
import org.xvm.asm.constants.MethodInfo;
import org.xvm.asm.constants.TypeConstant;
import org.xvm.asm.constants.TypeInfo;
import org.xvm.asm.constants.TypeInfo.MethodKind;
import org.xvm.asm.constants.TypedefConstant;
import org.xvm.asm.constants.UnresolvedNameConstant;
import org.xvm.asm.constants.UnresolvedTypeConstant;

import org.xvm.util.Hash;
import org.xvm.util.Severity;

import static org.xvm.util.Handy.checkElementsNonNull;
import static org.xvm.util.Handy.readIndex;
import static org.xvm.util.Handy.readMagnitude;
import static org.xvm.util.Handy.writeMagnitude;
import static org.xvm.util.Handy.writePackedLong;

/**
 * A Constant that represents the annotation of another type constant.
 */
public class Annotation
        extends Constant {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct an annotation.
     *
     * @param pool         the ConstantPool this constant belongs to
     * @param constClass   the class of the annotation
     * @param aconstParam  the parameters of the annotation, or null
     */
    public Annotation(ConstantPool pool, Constant constClass, Constant[] aconstParam) {
        super(pool);

        if (constClass == null) {
            throw new IllegalArgumentException("annotation class required");
        }
        if (!(constClass instanceof ClassConstant ||
              constClass instanceof UnresolvedNameConstant)) {
            throw new IllegalArgumentException("annotation is not a class " + constClass);
        }
        if (aconstParam != null) {
            checkElementsNonNull(aconstParam);
        }

        m_constClass = constClass;
        m_aParams    = aconstParam == null ? Constant.NO_CONSTS : aconstParam;
    }

    /**
     * Constructor used for deserialization.
     *
     * @param pool    the ConstantPool that will contain this Constant
     * @param in      the DataInput stream to read the Constant value from
     *
     * @throws IOException  if an issue occurs reading the Constant value
     */
    public Annotation(ConstantPool pool, DataInput in)
            throws IOException {
        super(pool);

        m_iClass = readIndex(in);

        int cParams = readMagnitude(in);
        if (cParams > 0) {
            int[] aiParam = new int[cParams];
            for (int i = 0; i < cParams; ++i) {
                aiParam[i] = readIndex(in);
            }
            m_aiParam = aiParam;
        }
    }

    @Override
    protected void resolveConstants() {
        ConstantPool pool = getConstantPool();

        m_constClass = pool.getConstant(m_iClass);

        assert m_constClass instanceof ClassConstant;

        int cParams = m_aiParam == null ? 0 : m_aiParam.length;
        if (cParams == 0) {
            m_aParams = NO_CONSTS;
        } else {
            Constant[] aParams = new Constant[cParams];
            for (int i = 0; i < cParams; ++i) {
                aParams[i] = pool.getConstant(m_aiParam[i]);
            }
            m_aParams = aParams;
        }
    }

    // ----- accessors -----------------------------------------------------------------------------

    /**
     * @return the class of the annotation
     */
    public Constant getAnnotationClass() {
        Constant constClass = m_constClass;

        // resolve any previously unresolved constant at this point
        Constant resolved = constClass.resolve();
        UseResolved: if (resolved != constClass && resolved != null) {
            if (resolved instanceof TypedefConstant constTypedef) {
                TypeConstant typeRef = constTypedef.getReferredToType();
                if (typeRef.isSingleUnderlyingClass(true)) {
                    resolved = typeRef.getSingleUnderlyingClass(true);
                } else {
                    // this is not a place to report any errors; just keep the constant unresolved
                    break UseResolved;
                }
            }
            // note that this TerminalTypeConstant could not have previously been registered
            // with the pool because it was not resolved, so changing the reference to the
            // underlying constant is still safe at this point
            assert constClass.getPosition() == -1;
            m_constClass = constClass = resolved;
        }

        return constClass;
    }

    /**
     * The display-safe counterpart of {@link #getAnnotationClass()}. It performs the same
     * resolution and returns the same constant, but does not cache resolved {@code m_constClass}.
     *
     * @return the constant {@link #getAnnotationClass()} would return, without caching it
     */
    private Constant peekAnnotationClass() {
        Constant resolved = m_constClass.resolve();
        if (resolved == null || resolved == m_constClass) {
            return m_constClass;
        }

        if (resolved instanceof TypedefConstant constTypedef) {
            // as in getAnnotationClass(): a typedef that does not name a single class is left alone
            TypeConstant typeRef = constTypedef.getReferredToType();
            return typeRef.isSingleUnderlyingClass(true)
                    ? typeRef.getSingleUnderlyingClass(true)
                    : m_constClass;
        }
        return resolved;
    }

    /**
     * @return the type of the annotation (which is always the terminal type constant of the
     *         annotation class)
     */
    public TypeConstant getAnnotationType() {
        Constant constAnno = getAnnotationClass();
        if (constAnno instanceof UnresolvedNameConstant constUnresolved) {
            UnresolvedTypeConstant typeUnresolved =
                    new UnresolvedTypeConstant(getConstantPool(), constUnresolved);
            // when the annotation name is resolved - update the type constant
            constUnresolved.addConsumer(constant -> typeUnresolved.resolve(constant.getType()));
            return typeUnresolved;
        }
        return constAnno.getType();
    }

    /**
     * @return the formal type of the annotation class
     */
    public TypeConstant getFormalType() {
        ClassConstant idAnno = (ClassConstant) getAnnotationClass();
        return ((ClassStructure) idAnno.getComponent()).getFormalType();
    }

    /**
     * @return an array of constants which are the parameters for the annotation
     */
    public Constant[] getParams() {
        return m_aParams;
    }

    /**
     * Allows the caller to provide resolved Annotation parameters.
     *
     * @param aParams  the new parameters (may include default parameter values)
     *
     * @return this annotation, holding the new parameters; or, if this annotation's hash is
     *         already cached, a new annotation with the new parameters, which the caller must put
     *         wherever this annotation is held
     */
    public Annotation resolveParams(Constant[] aParams) {
        if (!Arrays.equals(aParams, m_aParams)) {
            if (isHashCached()) {
                // we must never change the hashCode/equality for already registered constants
                return getConstantPool().ensureAnnotation(getAnnotationClass(), aParams);
            }

            m_aParams = aParams;
        }
        return this;
    }

    /**
     * Replace an annotation in an array of annotations.
     *
     * @param aAnno    the annotations
     * @param annoOld  the annotation to replace, matched by identity
     * @param annoNew  the annotation to put in its place
     *
     * @return the same array if it does not hold {@code annoOld}; otherwise a copy of it that
     *         holds {@code annoNew} in its place
     */
    static Annotation[] replace(Annotation[] aAnno, Annotation annoOld, Annotation annoNew) {
        return Arrays.stream(aAnno).noneMatch(anno -> anno == annoOld)
                ? aAnno
                : Arrays.stream(aAnno)
                        .map(anno -> anno == annoOld ? annoNew : anno)
                        .toArray(Annotation[]::new);
    }

    /**
     * @return true iff this annotation has an explicit getter
     */
    public boolean hasExplicitGetter() {
        ClassConstant       clzAnno  = (ClassConstant) getAnnotationClass();
        TypeInfo            infoAnno = clzAnno.getType().ensureTypeInfo();
        Set<MethodConstant> setImpls = infoAnno.findMethods("get", 0, MethodKind.Method);

        if (setImpls.isEmpty()) {
            return false;
        }

        MethodConstant idGet   = setImpls.iterator().next();
        MethodInfo     infoGet = infoAnno.getMethodById(idGet);
        return infoGet != null && !infoGet.getHead().isAbstract();
    }

    // ----- Constant methods ----------------------------------------------------------------------

    @Override
    public Format getFormat() {
        return Format.Annotation;
    }

    /**
     * Helper for Constant.
     *
     * @return true if this Annotation contains any unresolved constants
     */
    public boolean containsUnresolved() {
        if (isHashCached()) {
            return false;
        }

        if (getAnnotationClass().containsUnresolved()) {
            return true;
        }
        for (Constant param : m_aParams) {
            if (param.containsUnresolved()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Helper for Constant.
     */
    public void forEachUnderlying(Consumer<Constant> visitor) {
        visitor.accept(getAnnotationClass());
        for (Constant param : m_aParams) {
            visitor.accept(param);
        }
    }

    @Override
    protected int compareDetails(Constant obj) {
        if (!(obj instanceof Annotation that)) {
            return -1;
        }

        int n = this.getAnnotationClass().compareTo(that.getAnnotationClass());
        if (n == 0) {
            Constant[] aThisParam = this.m_aParams;
            Constant[] aThatParam = that.m_aParams;
            for (int i = 0, c = Math.min(aThisParam.length, aThatParam.length); i < c; ++i) {
                n = aThisParam[i].compareTo(aThatParam[i]);
                if (n != 0) {
                    return n;
                }
            }
            n = aThisParam.length - aThatParam.length;
        }

        return n;
    }

    @Override
    public String getValueString() {
        return "@" + peekAnnotationClass().getValueString() + renderParams("(", ")");
    }

    // ----- XvmStructure methods ------------------------------------------------------------------

    @Override
    protected void markModified() {
        // annotations are basically constants
        throw new UnsupportedOperationException();
    }

    @Override
    public void registerConstants(ConstantPool pool) {
        m_constClass = pool.register(getAnnotationClass());

        assert m_constClass instanceof ClassConstant;

        m_aParams = registerConstants(pool, m_aParams);
    }

    @Override
    protected void assemble(DataOutput out)
            throws IOException {
        out.writeByte(getFormat().ordinal());
        writeMagnitude(out, getAnnotationClass().getPosition());
        writePackedLong(out, m_aParams.length);
        for (Constant param : m_aParams) {
            writeMagnitude(out, param.getPosition());
        }
    }

    @Override
    public boolean validate(ErrorListener errs) {
        boolean fHalt = super.validate(errs);

        // it must be an annotation type
        if (getAnnotationType().getExplicitClassFormat() != Component.Format.ANNOTATION) {
            log(errs, Severity.ERROR, VE_CLASS_NOT_ANNOTATION, getAnnotationClass().getValueString());
            fHalt |= errs.isAbortDesired();
        }

        return fHalt;
    }

    @Override
    public String getDescription() {
        return "class=" + peekAnnotationClass().getValueString()
             + ", params=" + m_aParams.length
             + renderParams(", values=(", ")");
    }

    /**
     * @return the annotation's arguments joined with ", " and wrapped in the given prefix and
     *         suffix, or "" when there are none
     */
    private String renderParams(String sPrefix, String sSuffix) {
        return m_aParams.length == 0
                ? ""
                : Arrays.stream(m_aParams)
                        .map(Constant::getValueString)
                        .collect(Collectors.joining(", ", sPrefix, sSuffix));
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public int computeHashCode() {
        return Hash.of(m_aParams,
               Hash.of(getAnnotationClass()));
    }

    // ----- fields --------------------------------------------------------------------------------

    /**
     * Empty array of annotations.
     */
    public static final Annotation[] NO_ANNOTATIONS = new Annotation[0];

    /**
     * During disassembly, this holds the index of the class constant of the annotation.
     */
    private int m_iClass;

    /**
     * During disassembly, this holds the index of the annotation parameters.
     */
    private int[] m_aiParam;

    /**
     * The annotating class.
     */
    private Constant m_constClass;

    /**
     * The annotation parameters.
     */
    private Constant[] m_aParams;
}
