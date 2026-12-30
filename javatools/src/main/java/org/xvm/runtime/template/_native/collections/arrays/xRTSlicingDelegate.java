package org.xvm.runtime.template._native.collections.arrays;

import org.xvm.asm.ClassStructure;
import org.xvm.asm.Op;

import org.xvm.asm.constants.TypeConstant;

import org.xvm.runtime.ClassTemplate;
import org.xvm.runtime.Container;
import org.xvm.runtime.Frame;
import org.xvm.runtime.ObjectHandle;
import org.xvm.runtime.ObjectHandle.ExceptionHandle;
import org.xvm.runtime.TypeComposition;

import org.xvm.runtime.template.xException;

import org.xvm.runtime.template.collections.xArray.Mutability;

/**
 * The native {@code RTSlicingDelegate<Object>} implementation.
 */
public class xRTSlicingDelegate
        extends xRTDelegate {
    public static xRTSlicingDelegate INSTANCE;

    public xRTSlicingDelegate(Container container, ClassStructure structure, boolean fInstance) {
        super(container, structure, false);

        if (fInstance) {
            INSTANCE = this;
        }
    }

    @Override
    public void initNative() {
    }

    @Override
    public ClassTemplate getTemplate(TypeConstant type) {
        return this;
    }

    // ----- RTDelegate API ------------------------------------------------------------------------

    @Override
    protected int getPropertyCapacity(Frame frame, ObjectHandle hTarget, int iReturn) {
        return getPropertySize(frame, hTarget, iReturn);
    }

    @Override
    protected int setPropertyCapacity(Frame frame, ObjectHandle hTarget, long nCapacity) {
        SliceHandle hSlice = (SliceHandle) hTarget;

        return nCapacity == hSlice.m_cSize
            ? Op.R_NEXT
            : frame.raiseException(xException.readOnly(frame, hSlice.getMutability()));
    }

    @Override
    protected int invokeInsertElement(Frame frame, ObjectHandle hTarget,
                                      ObjectHandle.JavaLong hIndex, ObjectHandle hValue, int iReturn) {
        return frame.raiseException(
                xException.readOnly(frame, ((SliceHandle) hTarget).getMutability()));
    }

    @Override
    protected int invokeDeleteElement(Frame frame, ObjectHandle hTarget, ObjectHandle hValue, int iReturn) {
        return frame.raiseException(
                xException.readOnly(frame, ((SliceHandle) hTarget).getMutability()));
    }

    @Override
    public int invokeIndexOfElement(Frame frame, DelegateHandle hTarget, ObjectHandle hValue,
                                    long ofStart, int[] aiReturn) {
        SliceHandle hSlice   = (SliceHandle) hTarget;
        xRTDelegate template = (xRTDelegate) hSlice.f_hSource.getTemplate();
        return template == this
                ? Op.R_FALLBACK
                : template.invokeIndexOfElement(frame, hSlice, hValue, ofStart, aiReturn);
    }

    @Override
    public int invokeIndexOf(Frame frame, DelegateHandle hTarget, DelegateHandle hThat,
                             long ofStart, int[] aiReturn) {
        SliceHandle hSlice   = (SliceHandle) hTarget;
        xRTDelegate template = (xRTDelegate) hSlice.f_hSource.getTemplate();
        return template == this
                ? Op.R_FALLBACK
                : template.invokeIndexOf(frame, hSlice, hThat, ofStart, aiReturn);
    }

    @Override
    public DelegateHandle fill(DelegateHandle hTarget, int cSize, ObjectHandle hValue) {
        return null;
    }

    @Override
    public DelegateHandle deleteRange(DelegateHandle hTarget, long ofStart, long cSize) {
        return null;
    }

    @Override
    public DelegateHandle slice(DelegateHandle hTarget, long ofStart, long cSize, boolean fReverse) {
        SliceHandle    hSlice  = (SliceHandle) hTarget;
        DelegateHandle hSource = hSlice.f_hSource;

        return ofStart == 0 && cSize == hSlice.m_cSize && !fReverse
                ? hSlice
                : ((xRTDelegate) hSource.getTemplate()).slice(hSource,
                        ofStart + hSlice.f_ofStart, cSize, fReverse ^ hSlice.f_fReverse);
    }

    @Override
    protected DelegateHandle createCopyImpl(DelegateHandle hTarget, Mutability mutability,
                                            long ofStart, long cSize, boolean fReverse) {
        SliceHandle    hSlice  = (SliceHandle) hTarget;
        DelegateHandle hSource = hSlice.f_hSource;

        long ofSource = cSize == 0 ? 0 : translateIndex(hSlice,
                hSlice.f_fReverse ? ofStart + cSize - 1 : ofStart);
        return ((xRTDelegate) hSource.getTemplate()).createCopyImpl(hSource, mutability,
                ofSource, cSize, fReverse ^ hSlice.f_fReverse);
    }

    @Override
    protected int extractArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex, int iReturn) {
        SliceHandle    hSlice  = (SliceHandle) hTarget;
        DelegateHandle hSource = hSlice.f_hSource;

        return ((xRTDelegate) hSource.getTemplate()).
                extractArrayValue(frame, hSource, translateIndex(hSlice, lIndex), iReturn);
    }

    @Override
    protected int assignArrayValueImpl(Frame frame, DelegateHandle hTarget, long lIndex,
                                       ObjectHandle hValue) {
        SliceHandle    hSlice  = (SliceHandle) hTarget;
        DelegateHandle hSource = hSlice.f_hSource;

        return ((xRTDelegate) hSource.getTemplate()).
                assignArrayValue(frame, hSource, translateIndex(hSlice, lIndex), hValue);
    }

    private static long translateIndex(SliceHandle hSlice, long lIndex) {
        return hSlice.f_fReverse
                ? hSlice.f_ofStart + hSlice.m_cSize - 1 - lIndex
                : hSlice.f_ofStart + lIndex;
    }

    /**
     * Materialize the slice into an independent storage with the requested mutability.
     */
    public int invokeReify(Frame frame, DelegateHandle hTarget, Mutability mutability, int iReturn) {
        SliceHandle    hSlice  = (SliceHandle) hTarget;
        DelegateHandle hSource = hSlice.f_hSource;
        long           ofStart = hSlice.f_ofStart;
        long           cSize   = hSlice.m_cSize;
        long           cSource = hSource.getSize();

        if (cSize > 0 && ofStart + cSize > cSource) {
            long iMissing = hSlice.f_fReverse ? ofStart + cSize - 1 : Math.max(ofStart, cSource);
            return frame.raiseException(xException.outOfBounds(frame, iMissing, cSource));
        }

        if (hSource.getTemplate() instanceof xRTView) {
            // use logical element indexes for slices of views with a different element format
            ObjectHandle[] ahValue;
            try {
                ahValue = toArray(frame, hSlice);
            } catch (ExceptionHandle.WrapperException e) {
                return frame.raiseException(e);
            }

            TypeConstant   typeEl = hSource.getType().getParamType(0);
            DelegateHandle hCopy  = getArrayTemplate(typeEl).createDelegate(
                    frame.f_context.f_container, typeEl, ahValue.length, ahValue, mutability);
            return frame.assignValue(iReturn, hCopy);
        }
        return frame.assignValue(iReturn, createCopyImpl(hSlice, mutability, 0, cSize, false));
    }

    // ----- handle --------------------------------------------------------------------------------

    /**
     * Make a slicing handle into the specified source.
     */
    public SliceHandle makeHandle(DelegateHandle hSource, long ofStart, long cSize, boolean fReverse) {
        TypeConstant typeElement = hSource.getType().getParamType(0);
        TypeConstant typeSlice   = typeElement.getConstantPool().
                ensureParameterizedTypeConstant(getClassConstant().getType(), typeElement);
        return new SliceHandle(ensureClass(hSource.getComposition().getContainer(), typeSlice),
                hSource, Mutability.Fixed, (int) ofStart, (int) cSize, fReverse);
    }

    /**
     * Array slice delegate.
     */
    public static class SliceHandle
            extends DelegateHandle {
        public final DelegateHandle f_hSource;
        public final long           f_ofStart;
        public final boolean        f_fReverse;

        protected SliceHandle(TypeComposition clazz, DelegateHandle hSource,
                              Mutability mutability, long ofStart, long cSize, boolean fReverse) {
            super(clazz, mutability);

            f_hSource  = hSource;
            f_ofStart  = ofStart;
            f_fReverse = fReverse;
            m_cSize    = cSize;
        }

        @Override
        public int step() {
            return f_fReverse ? -1 : 1;
        }

        @Override
        public int firstIndex() {
            return (int) translateIndex(this, 0);
        }

        @Override
        public boolean checkAssign(ObjectHandle hValue) {
            return f_hSource.checkAssign(hValue);
        }

        @Override
        public String toString() {
            return super.toString() + " @" + f_ofStart;
        }
    }

    /**
     * A slice's identity is the source it projects plus the window it projects through.
     */
    @Override
    public boolean compareIdentity(ObjectHandle hValue1, ObjectHandle hValue2) {
        if (hValue1 == hValue2) {
            return true;
        }

        if (!(hValue1 instanceof SliceHandle h1) || !(hValue2 instanceof SliceHandle h2)) {
            return false;
        }

        DelegateHandle hSource1 = h1.f_hSource;
        DelegateHandle hSource2 = h2.f_hSource;

        return h1.getMutability() == h2.getMutability()
            && h1.m_cSize         == h2.m_cSize
            && h1.f_ofStart       == h2.f_ofStart
            && h1.f_fReverse      == h2.f_fReverse
            && hSource1.getTemplate() == hSource2.getTemplate()
            && hSource1.getTemplate().compareIdentity(hSource1, hSource2);
    }
}
