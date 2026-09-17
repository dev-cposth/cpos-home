/*
 * Copyright 2026, CPOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.quickstep.util;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.window.RemoteTransition;
import android.window.TransitionFilter;

import androidx.annotation.Nullable;

import com.android.wm.shell.shared.IShellTransitions;

/**
 * Shell's transitions interface as Android 14 SystemUI serves it. Android 15 renamed the interface
 * but kept the transactions Android 14 has, so only the name each call carries differs: under the
 * new name SystemUI rejects every call, and the launcher's remote transitions, such as closing an
 * app into its icon, are never registered. Android 14 has none of the later transactions, so those
 * do nothing here.
 */
public final class LegacyShellTransitions extends IShellTransitions.Default {

    private static final String TAG = "LegacyShellTransitions";
    private static final String DESCRIPTOR = "com.android.wm.shell.transition.IShellTransitions";
    private static final int TRANSACTION_REGISTER_REMOTE = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int TRANSACTION_UNREGISTER_REMOTE = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int TRANSACTION_GET_SHELL_APPLY_TOKEN = IBinder.FIRST_CALL_TRANSACTION + 3;

    private final IBinder mRemote;

    private LegacyShellTransitions(IBinder remote) {
        mRemote = remote;
    }

    /** The shell transitions behind this binder, spoken to under the name it is served with */
    @Nullable
    public static IShellTransitions asInterface(@Nullable IBinder binder) {
        if (binder == null) {
            return null;
        }
        try {
            if (DESCRIPTOR.equals(binder.getInterfaceDescriptor())) {
                return new LegacyShellTransitions(binder);
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Cannot read the shell transitions interface name", e);
        }
        return IShellTransitions.Stub.asInterface(binder);
    }

    @Override
    public void registerRemote(TransitionFilter filter, RemoteTransition remoteTransition)
            throws RemoteException {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeTypedObject(filter, 0);
            data.writeTypedObject(remoteTransition, 0);
            mRemote.transact(TRANSACTION_REGISTER_REMOTE, data, null, IBinder.FLAG_ONEWAY);
        } finally {
            data.recycle();
        }
    }

    @Override
    public void unregisterRemote(RemoteTransition remoteTransition) throws RemoteException {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeTypedObject(remoteTransition, 0);
            mRemote.transact(TRANSACTION_UNREGISTER_REMOTE, data, null, IBinder.FLAG_ONEWAY);
        } finally {
            data.recycle();
        }
    }

    @Override
    public IBinder getShellApplyToken() throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            mRemote.transact(TRANSACTION_GET_SHELL_APPLY_TOKEN, data, reply, 0);
            reply.readException();
            return reply.readStrongBinder();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    @Override
    public IBinder asBinder() {
        return mRemote;
    }

    @Override
    public String toString() {
        return "LegacyShellTransitions(" + mRemote + ")";
    }
}
