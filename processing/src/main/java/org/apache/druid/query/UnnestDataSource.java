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

package org.apache.druid.query;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;
import org.apache.druid.error.InvalidInput;
import org.apache.druid.java.util.common.IAE;
import org.apache.druid.query.filter.DimFilter;
import org.apache.druid.query.filter.SegmentPruner;
import org.apache.druid.segment.SegmentMapFunction;
import org.apache.druid.segment.UnnestSegment;
import org.apache.druid.segment.VirtualColumn;
import org.apache.druid.segment.VirtualColumns;
import org.apache.druid.segment.join.JoinType;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The data source for representing an unnest operation.
 * An unnest data source has the following:
 * a base data source which is to be unnested
 * the column name of the MVD which will be unnested
 * the name of the column that will hold the unnested values
 * and an allowlist serving as a filter of which values in the MVD will be unnested.
 * <p>
 * The join type says what happens to a base row that yields no value, because its value is null or empty or because
 * none of its values match the unnest filter. With {@link JoinType#INNER}, the default, it gives no row. With
 * {@link JoinType#LEFT} it gives one row whose unnested value is null; the unnest filter is then the join condition,
 * as in SQL's {@code LEFT JOIN UNNEST(...) ON ...}.
 */
public class UnnestDataSource implements DataSource
{
  private final DataSource base;
  private final VirtualColumn virtualColumn;

  @Nullable
  private final DimFilter unnestFilter;

  private final JoinType joinType;

  private UnnestDataSource(
      DataSource dataSource,
      VirtualColumn virtualColumn,
      DimFilter unnestFilter,
      JoinType joinType
  )
  {
    this.base = dataSource;
    this.virtualColumn = virtualColumn;
    this.unnestFilter = unnestFilter;
    this.joinType = joinType;
  }

  public static UnnestDataSource create(
      DataSource base,
      VirtualColumn virtualColumn,
      @Nullable DimFilter unnestFilter
  )
  {
    return create(base, virtualColumn, unnestFilter, null);
  }

  /**
   * @param joinType {@link JoinType#INNER} (the default, if null) or {@link JoinType#LEFT}
   */
  @JsonCreator
  public static UnnestDataSource create(
      @JsonProperty("base") DataSource base,
      @JsonProperty("virtualColumn") VirtualColumn virtualColumn,
      @Nullable @JsonProperty("unnestFilter") DimFilter unnestFilter,
      @Nullable @JsonProperty("joinType") JoinType joinType
  )
  {
    final JoinType theJoinType = joinType == null ? JoinType.INNER : joinType;
    if (theJoinType != JoinType.INNER && theJoinType != JoinType.LEFT) {
      throw InvalidInput.exception("Unnest supports joinType INNER or LEFT, got [%s]", theJoinType);
    }
    return new UnnestDataSource(base, virtualColumn, unnestFilter, theJoinType);
  }

  @JsonProperty("base")
  public DataSource getBase()
  {
    return base;
  }

  @JsonProperty("virtualColumn")
  public VirtualColumn getVirtualColumn()
  {
    return virtualColumn;
  }

  @JsonProperty("unnestFilter")
  public DimFilter getUnnestFilter()
  {
    return unnestFilter;
  }

  public JoinType getJoinType()
  {
    return joinType;
  }

  /**
   * The join type as serialized: omitted when it is the default, {@link JoinType#INNER}, so that inner unnests
   * serialize as they did before the field existed.
   */
  @Nullable
  @JsonProperty("joinType")
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public JoinType getJoinTypeForSerialization()
  {
    return joinType == JoinType.INNER ? null : joinType;
  }

  @Override
  public Set<String> getTableNames()
  {
    return base.getTableNames();
  }

  @Override
  public List<DataSource> getChildren()
  {
    return ImmutableList.of(base);
  }

  @Override
  public DataSource withChildren(List<DataSource> children)
  {
    if (children.size() != 1) {
      throw new IAE("Expected [1] child, got [%d]", children.size());
    }

    return new UnnestDataSource(children.get(0), virtualColumn, unnestFilter, joinType);
  }

  @Override
  public boolean isCacheable(boolean isBroker)
  {
    return false;
  }

  @Override
  public boolean isGlobal()
  {
    return base.isGlobal();
  }

  @Override
  public boolean isProcessable()
  {
    return base.isProcessable();
  }

  @Override
  public SegmentMapFunction createSegmentMapFunction(Query query)
  {
    return base.createSegmentMapFunction(query)
               .thenMap(segment -> new UnnestSegment(segment, virtualColumn, unnestFilter, joinType == JoinType.LEFT));
  }

  @Nullable
  @Override
  public SegmentPruner createSegmentPruner(@Nullable DimFilter filter, VirtualColumns virtualColumns)
  {
    return base.createSegmentPruner(filter, VirtualColumns.create(virtualColumn).plus(virtualColumns));
  }

  @Override
  public Set<String> getReservedColumns()
  {
    // base.getReservedColumns() is not included, because UnnestCursorFactory applies virtual columns
    // in an isolated namespace (using PostJoinCursor) that would not interfere with the base.
    final Set<String> names = new HashSet<>(virtualColumn.requiredColumns());
    names.add(virtualColumn.getOutputName());
    if (unnestFilter != null) {
      names.addAll(unnestFilter.getRequiredColumns());
    }
    return names;
  }

  @Override
  public boolean mayFilterRows()
  {
    return true;
  }

  @Override
  public byte[] getCacheKey()
  {
    // The column being unnested would need to be part of the cache key
    // as the results are dependent on what column is being unnested.
    // Currently, it is not cacheable.
    // Future development should use the table name and column came to
    // create an appropriate cac
    return null;
  }

  @Override
  public String toString()
  {
    return "UnnestDataSource{" +
           "base=" + base +
           ", column='" + virtualColumn + '\'' +
           ", unnestFilter='" + unnestFilter + '\'' +
           ", joinType=" + joinType +
           '}';
  }

  @Override
  public boolean equals(Object o)
  {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    UnnestDataSource that = (UnnestDataSource) o;
    return base.equals(that.base)
           && virtualColumn.equals(that.virtualColumn)
           && Objects.equals(unnestFilter, that.unnestFilter)
           && joinType == that.joinType;
  }

  @Override
  public int hashCode()
  {
    return Objects.hash(base, virtualColumn, unnestFilter, joinType);
  }
}


