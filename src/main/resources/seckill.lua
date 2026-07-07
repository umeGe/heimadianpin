-- 1.参数列表
--1.1优惠券ID
local voucherId = ARGV[1]
--1.2用户ID
local userId = ARGV[2]
local orderId = ARGV[3]
--1.3当前时间
local currentTime = tonumber(ARGV[4])

--2.数据key
--2.1库存key
local stockKey = 'seckill:stock:' .. voucherId
--2.2订单key
local orderKey = 'seckill:order:' .. voucherId
--2.3开始时间key
local beginKey = 'seckill:begin:' .. voucherId
--2.4结束时间key
local endKey = 'seckill:end:' .. voucherId

local stock = tonumber(redis.call('get',stockKey))
local beginTime = tonumber(redis.call('get',beginKey))
local endTime = tonumber(redis.call('get',endKey))


--3.执行脚本

--3.1判断库存是否足够
if(not stock or stock <= 0)then
    return 1
end
--3.2判断用户是否下单
if(redis.call('sismember',orderKey,userId) == 1)then
    return 2
end
if(currentTime < beginTime)then
    return 3
end

if(currentTime > endTime)then
    return 4
end
--3.3扣减库存
redis.call('incrby',stockKey,-1)
--3.4记录用户下单
redis.call('sadd',orderKey,userId)
-- 发送到消息队列中  XADD stream.orders * k1 v1 k2 v2 ...
redis.call('xadd','stream.orders','*','userId',userId,'voucherId',voucherId,'id',orderId)
return 0