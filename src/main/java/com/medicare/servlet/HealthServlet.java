package com.medicare.servlet;

import com.medicare.config.DBConfig;
import com.medicare.util.JsonUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public class HealthServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        boolean dbOk = DBConfig.testConnection();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("application", "MediCare Integrated Healthcare Management System");
        data.put("databaseConnected", dbOk);
        JsonUtil.sendSuccess(resp, dbOk ? "System healthy" : "Database connection unavailable", data);
    }
}
