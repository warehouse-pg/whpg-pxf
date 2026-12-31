package org.greenplum.pxf.api.examples;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.greenplum.pxf.api.OneRow;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * PXF Accessor for writing text data into a local file.
 * <p>
 * Demo implementation. It is a part of the PXF application, so it writes only to
 * /tmp/pxf and does not let the user choose another directory.
 */
public class DemoFileWritableAccessor extends DemoAccessor {

    private static final Path DIRECTORY = Paths.get("/tmp/pxf");

    private final Path directory;
    private OutputStream out;

    public DemoFileWritableAccessor() {
        this(DIRECTORY);
    }

    DemoFileWritableAccessor(Path directory) {
        this.directory = directory;
    }

    /**
     * Opens the resource for write.
     *
     * @return true if the resource is successfully opened
     * @throws Exception if opening the resource failed
     */
    @Override
    public boolean openForWrite() throws Exception {
        if (!directory.equals(Paths.get("/", context.getDataSource()).normalize())) {
            throw new IllegalArgumentException(String.format("Demo accessor can write only to '%s'", directory));
        }

        Files.createDirectories(directory);
        if (Files.isSymbolicLink(directory)) {
            throw new IOException(String.format("'%s' is a symbolic link", directory));
        }

        // CREATE_NEW fails if the file exists
        Path file = directory.resolve(String.format("%s_%d", context.getTransactionId(), context.getSegmentId()));
        out = new BufferedOutputStream(Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
        return true;
    }

    /**
     * Writes the next object.
     *
     * @param onerow the object to be written
     * @return true if the write succeeded
     * @throws Exception writing to the resource failed
     */
    @Override
    public boolean writeNextObject(OneRow onerow) throws Exception {
        out.write((byte[]) onerow.getData());
        return true;
    }

    /**
     * Closes the resource for write.
     *
     * @throws Exception if closing the resource failed
     */
    @Override
    public void closeForWrite() throws Exception {
        if (out != null) {
            out.flush();
            out.close();
        }
    }
}
