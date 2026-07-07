package com.hmdp.utils;

import com.aliyun.oss.ClientException;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.OSSException;
import com.hmdp.config.AliOssProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Slf4j
@Component
public class AliOssUtil {

    private static final DateTimeFormatter DATE_PATH_FORMAT =
            DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final String endpoint;
    private final String accessKeyId;
    private final String accessKeySecret;
    private final String bucketName;

    public AliOssUtil(AliOssProperties properties) {
        this.endpoint = properties.getEndpoint();
        this.accessKeyId = properties.getAccessKeyId();
        this.accessKeySecret = properties.getAccessKeySecret();
        this.bucketName = properties.getBucketName();
    }

    public String upload(MultipartFile image) {
        if (image == null || image.isEmpty()) {
            throw new IllegalArgumentException("上传文件不能为空");
        }
        //检查阿里云oss配置是否完整
        validateConfiguration();

        //按照业务分类 + 日期组织 + UUID + 文件后缀重新得到文件名
        String objectName = createObjectName(image.getOriginalFilename());
        OSS ossClient = new OSSClientBuilder()
                .build(endpoint, accessKeyId, accessKeySecret);

        //得到文件字节流
        try (InputStream inputStream = image.getInputStream()) {
            ossClient.putObject(bucketName, objectName, inputStream);
        } catch (IOException e) {
            throw new RuntimeException("读取上传文件失败", e);
        } catch (OSSException e) {
            log.error("OSS 服务端拒绝上传：错误码={}，错误信息={}，请求ID={}",
                    e.getErrorCode(), e.getErrorMessage(), e.getRequestId());
            throw e;
        } catch (ClientException e) {
            log.error("OSS 客户端上传失败：{}", e.getMessage());
            throw e;
        } finally {
            ossClient.shutdown();
        }

        String fileUrl = baseUrl() + objectName;
        log.info("文件已上传至 OSS：{}", fileUrl);
        return fileUrl;
    }

    public void delete(String fileUrlOrObjectName) {
        if (fileUrlOrObjectName == null || fileUrlOrObjectName.trim().isEmpty()) {
            throw new IllegalArgumentException("文件名称不能为空");
        }
        validateConfiguration();

        String objectName = fileUrlOrObjectName.trim();
        String baseUrl = baseUrl();
        if (objectName.startsWith(baseUrl)) {
            objectName = objectName.substring(baseUrl.length());
        }
        while (objectName.startsWith("/")) {
            objectName = objectName.substring(1);
        }

        OSS ossClient = new OSSClientBuilder()
                .build(endpoint, accessKeyId, accessKeySecret);
        try {
            ossClient.deleteObject(bucketName, objectName);
        } finally {
            ossClient.shutdown();
        }
    }

    private String createObjectName(String originalFilename) {
        String suffix = "";
        if (originalFilename != null) {
            //得到文件后缀下标
            int dotIndex = originalFilename.lastIndexOf('.');
            //得到文件后缀
            if (dotIndex >= 0 && dotIndex < originalFilename.length() - 1) {
                suffix = originalFilename.substring(dotIndex);
            }
        }
        return "blogs/"
                + LocalDate.now().format(DATE_PATH_FORMAT)
                + "/"
                + UUID.randomUUID()
                + suffix;
    }

    private String baseUrl() {
        return "https://" + bucketName + "." + endpoint + "/";
    }

    private void validateConfiguration() {
        if (isBlank(endpoint)
                || isBlank(accessKeyId)
                || isBlank(accessKeySecret)
                || isBlank(bucketName)) {
            throw new IllegalStateException("阿里云 OSS 配置不完整");
        }
    }


    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
