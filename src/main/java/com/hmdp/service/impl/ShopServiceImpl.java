package com.hmdp.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private ShopMapper shopMapper;

    @Override
    public Result queryShopByType(Integer typeId, Integer current, Double x, Double y) {
        //判断是否需要计算距离
        if(x == null || y == null){
            Page<Shop> page = query()
                    .eq("type_id",typeId)
                    .page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE));
            return Result.ok(page.getRecords());
        }
        //由于redis不能实现分页查询，所以需要读取所有的数据，然后进行跳过
        Integer from = (current -1) * SystemConstants.DEFAULT_PAGE_SIZE;
        Integer to = current * SystemConstants.DEFAULT_PAGE_SIZE;

        //获取to个距离(x,y)5000米内的数据
        String key = RedisConstants.SHOP_GEO_KEY + typeId;
        GeoResults<RedisGeoCommands.GeoLocation<String>> geoResults = stringRedisTemplate.opsForGeo()
                .search(key,
                        GeoReference.fromCoordinate(x,y),
                        new Distance(5000),
                        RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().limit(to));
        //判断是否有满足条件的数据
        if(geoResults == null)
            return Result.ok(Collections.emptyList());
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> list = geoResults.getContent();
        //判断是否还有足够数据以供查询
        if (list.size() <= from)
            return Result.ok(Collections.emptyList());
        //开始截取数据
        List<String> ids = new ArrayList<>(list.size());
        List<Double> distances = new ArrayList<>(list.size());
        list.stream().skip(from).forEach(geoResult -> {
            //获得商店id和距离
            ids.add((geoResult.getContent().getName()));
            distances.add(geoResult.getDistance().getValue());
        });
        String idStr = String.join(",", ids);
        List<Shop> shops = query().in("id",ids).last("order by field(id,"+idStr+")").list();
        for(int i=0;i<shops.size();i++){
            shops.get(i).setDistance(distances.get(i));
        }
        return Result.ok(shops);
    }


}
