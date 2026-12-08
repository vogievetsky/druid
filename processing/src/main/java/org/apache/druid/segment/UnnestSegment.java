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

package org.apache.druid.segment;

import org.apache.druid.query.filter.DimFilter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public class UnnestSegment extends WrappedSegment
{
  private final VirtualColumn unnestColumn;
  @Nullable
  private final DimFilter filter;
  private final boolean isLeftJoin;

  public UnnestSegment(
      Segment delegate,
      VirtualColumn unnestColumn,
      @Nullable DimFilter filter
  )
  {
    this(delegate, unnestColumn, filter, false);
  }

  public UnnestSegment(
      Segment delegate,
      VirtualColumn unnestColumn,
      @Nullable DimFilter filter,
      boolean isLeftJoin
  )
  {
    super(delegate);
    this.unnestColumn = unnestColumn;
    this.filter = filter;
    this.isLeftJoin = isLeftJoin;
  }
  
  @Nullable
  @Override
  public <T> T as(@Nonnull Class<T> clazz)
  {
    if (CursorFactory.class.equals(clazz)) {
      return (T) new UnnestCursorFactory(delegate.as(CursorFactory.class), unnestColumn, filter, isLeftJoin);
    } else if (TimeBoundaryInspector.class.equals(clazz)) {
      // Unnesting may remove rows, but does not modify __time.
      return (T) WrappedTimeBoundaryInspector.create(delegate.as(TimeBoundaryInspector.class));
    } else if (TopNOptimizationInspector.class.equals(clazz)) {
      // Not every dictionary id is present even with no filter: NULL and empty rows give no row, so a value that only
      // appears in such rows (null, or a value of another column) is missing from the unnested rows.
      return (T) new SimpleTopNOptimizationInspector(false);
    }
    return null;
  }

  @Override
  public String getDebugString()
  {
    return "unnest->" + delegate.getDebugString();
  }
}
